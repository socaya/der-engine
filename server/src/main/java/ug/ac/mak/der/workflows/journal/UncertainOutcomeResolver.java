package ug.ac.mak.der.workflows.journal;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import ug.ac.mak.der.integration.dhis2.Dhis2ReferenceClient;
import ug.ac.mak.der.security.AuditEvent;
import ug.ac.mak.der.security.SecurityAuditRepository;
import ug.ac.mak.der.workflows.aggregate.OperationJournalEntry;
import ug.ac.mak.der.workflows.aggregate.OperationJournalRepository;

/**
 * Proposal §2.5 / §3.3 — Identity-aware uncertain-acknowledgement resolver.
 *
 * <p>When a network timeout, connection reset, or server crash leaves a
 * journal row in {@link OperationJournalEntry.State#UNKNOWN_OUTCOME}, blindly
 * retrying risks duplicate business objects or overwriting a newer central
 * edit. This service probes Central DHIS2 by DHIS2 object identity first:</p>
 * <ul>
 *   <li>Object already present on Central with matching value → mark
 *       {@code CENTRAL_ACCEPTED}.</li>
 *   <li>Object present on Central with divergent value → mark
 *       {@code CONFLICT_REVIEW} for operator inspection.</li>
 *   <li>Object absent on Central (404 / empty) → requeue to {@code PENDING}
 *       for safe retry.</li>
 * </ul>
 */
@Service
public class UncertainOutcomeResolver {

    private static final Logger LOG = LoggerFactory.getLogger(UncertainOutcomeResolver.class);

    /** Pluggable probe seam so unit tests can simulate Central state. */
    @FunctionalInterface
    public interface CentralProbe {
        ProbeResult probe(OperationJournalEntry entry) throws Exception;
    }

    public enum ProbeStatus { MATCHED, DIVERGED, ABSENT, UNREACHABLE }

    public record ProbeResult(ProbeStatus status, String detail) { }

    private final OperationJournalRepository journal;
    private final JdbcTemplate jdbc;
    private final Dhis2ReferenceClient dhis2;
    private final SecurityAuditRepository audit;
    private volatile CentralProbe probe;

    public UncertainOutcomeResolver(final OperationJournalRepository journal,
                                    final JdbcTemplate jdbc,
                                    final Dhis2ReferenceClient dhis2,
                                    final SecurityAuditRepository audit) {
        this.journal = Objects.requireNonNull(journal, "journal");
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.dhis2 = dhis2;
        this.audit = audit;
        this.probe = this::defaultProbe;
    }

    /** Test seam. */
    public void setProbe(final CentralProbe probe) {
        this.probe = Objects.requireNonNull(probe, "probe");
    }

    /**
     * Resolves up to {@code limit} rows currently in {@code UNKNOWN_OUTCOME}.
     *
     * @return counts of resolved rows.
     */
    public ResolutionSummary resolveAll(final int limit) {
        final List<OperationJournalEntry> rows = journal.findByState(
                OperationJournalEntry.State.UNKNOWN_OUTCOME, Math.max(1, Math.min(limit, 100)));
        int accepted = 0;
        int conflicted = 0;
        int requeued = 0;
        int deferred = 0;

        for (final OperationJournalEntry entry : rows) {
            final ProbeResult res;
            try {
                res = probe.probe(entry);
            } catch (Exception ex) {
                LOG.warn("uncertain-outcome probe failed for {}: {}",
                        entry.operationId(), ex.getMessage());
                deferred++;
                continue;
            }
            switch (res.status()) {
                case MATCHED -> {
                    updateState(entry, OperationJournalEntry.State.CENTRAL_ACCEPTED,
                            "verified on Central after uncertain ACK: " + res.detail());
                    accepted++;
                }
                case DIVERGED -> {
                    updateState(entry, OperationJournalEntry.State.CONFLICT_REVIEW,
                            "central diverged after uncertain ACK: " + res.detail());
                    conflicted++;
                }
                case ABSENT -> {
                    journal.requeuePending(entry.operationId());
                    requeued++;
                }
                case UNREACHABLE -> deferred++;
            }
        }
        return new ResolutionSummary(accepted, conflicted, requeued, deferred);
    }

    private void updateState(final OperationJournalEntry entry,
                             final OperationJournalEntry.State state,
                             final String note) {
        jdbc.update(
                "UPDATE der.operation_journal SET state = ?, last_error = ?, updated_at = now() "
                        + "WHERE operation_id = ?",
                state.name(), note, entry.operationId());
        if (audit != null) {
            audit.append(new AuditEvent(
                    "JOURNAL_UNKNOWN_OUTCOME_RESOLVED",
                    AuditEvent.Outcome.SUCCESS,
                    entry.submittedBy(), null, null, null,
                    Map.of(
                            "operationId", entry.operationId().toString(),
                            "entityType", entry.entityType().name(),
                            "resolvedState", state.name(),
                            "detail", note)),
                    Instant.now());
        }
    }

    private ProbeResult defaultProbe(final OperationJournalEntry entry) {
        if (dhis2 == null) {
            return new ProbeResult(ProbeStatus.UNREACHABLE, "dhis2 client unavailable");
        }
        try {
            final JsonNode payload = entry.payload();
            return switch (entry.entityType()) {
                case AGGREGATE_DATA_VALUE -> probeAggregate(payload);
                case EVENT, PROGRAM_STAGE_EVENT -> probeTrackerObject(
                        "/api/tracker/events/", extractUid(payload, "event", entry.entityRef()));
                case TRACKED_ENTITY -> probeTrackerObject(
                        "/api/tracker/trackedEntities/",
                        extractUid(payload, "trackedEntity", entry.entityRef()));
                case ENROLLMENT -> probeTrackerObject(
                        "/api/tracker/enrollments/",
                        extractUid(payload, "enrollment", entry.entityRef()));
                default -> new ProbeResult(ProbeStatus.ABSENT, "requeue non-probed entity");
            };
        } catch (Exception ex) {
            final String msg = String.valueOf(ex.getMessage());
            if (msg.contains("404") || msg.contains("Not Found")) {
                return new ProbeResult(ProbeStatus.ABSENT, "not found on central");
            }
            return new ProbeResult(ProbeStatus.UNREACHABLE, msg);
        }
    }

    private ProbeResult probeAggregate(final JsonNode payload) throws Exception {
        if (payload == null) {
            return new ProbeResult(ProbeStatus.ABSENT, "empty payload");
        }
        final String ds = payload.path("dataSet").asText("");
        final String ou = payload.path("orgUnit").asText("");
        final String pe = payload.path("period").asText("");
        if (ds.isBlank() || ou.isBlank() || pe.isBlank()) {
            return new ProbeResult(ProbeStatus.ABSENT, "incomplete aggregate key");
        }
        final JsonNode remote = dhis2.fetchJson(
                "/api/dataValueSets?dataSet=" + ds + "&orgUnit=" + ou + "&period=" + pe);
        final JsonNode remoteDvs = remote == null ? null : remote.path("dataValues");
        final JsonNode localDvs = payload.path("dataValues");
        if (remoteDvs == null || !remoteDvs.isArray() || remoteDvs.isEmpty()
                || !localDvs.isArray() || localDvs.isEmpty()) {
            return new ProbeResult(ProbeStatus.ABSENT, "no matching cells on central");
        }
        int matched = 0;
        for (final JsonNode ldv : localDvs) {
            final String de = ldv.path("dataElement").asText("");
            final String coc = ldv.path("categoryOptionCombo").asText("HllvX50cXC0");
            final String val = ldv.path("value").asText("");
            boolean found = false;
            for (final JsonNode rdv : remoteDvs) {
                if (de.equals(rdv.path("dataElement").asText(""))
                        && coc.equals(rdv.path("categoryOptionCombo").asText("HllvX50cXC0"))) {
                    found = true;
                    final String rVal = rdv.path("value").asText("");
                    if (!val.equals(rVal)) {
                        return new ProbeResult(ProbeStatus.DIVERGED,
                                "cell " + de + "." + coc + " local=" + val + " central=" + rVal);
                    }
                    matched++;
                    break;
                }
            }
            if (!found) {
                return new ProbeResult(ProbeStatus.ABSENT, "missing cell " + de);
            }
        }
        return matched == localDvs.size()
                ? new ProbeResult(ProbeStatus.MATCHED, matched + " aggregate cells verified")
                : new ProbeResult(ProbeStatus.ABSENT, "partial match");
    }

    private ProbeResult probeTrackerObject(final String prefix, final String uid) throws Exception {
        if (uid == null || uid.isBlank()) {
            return new ProbeResult(ProbeStatus.ABSENT, "missing uid");
        }
        final JsonNode remote = dhis2.fetchJson(prefix + uid);
        if (remote != null && !remote.isMissingNode() && !remote.isNull()) {
            return new ProbeResult(ProbeStatus.MATCHED, "object " + uid + " present on central");
        }
        return new ProbeResult(ProbeStatus.ABSENT, "object " + uid + " absent");
    }

    private static String extractUid(final JsonNode payload, final String field,
                                     final String fallback) {
        if (payload != null && payload.hasNonNull(field)) {
            return payload.get(field).asText();
        }
        return fallback;
    }

    public record ResolutionSummary(int accepted, int conflicted, int requeued, int deferred) { }
}
