package ug.ac.mak.der.workflows.journal;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ug.ac.mak.der.workflows.aggregate.OperationJournalEntry;
import ug.ac.mak.der.workflows.aggregate.OperationJournalRepository;

/**
 * Transitions CONFLICT_REVIEW rows via admin action. ADR-0009.
 *
 * <p>Resolve: transition CONFLICT_REVIEW to CENTRAL_ACCEPTED or CENTRAL_REJECTED
 * with rationale + resolver uid.</p>
 *
 * <p>Re-journal: clone the row to a new PENDING entry referencing the original
 * via {@code supersedes} so Phase 04's worker retries without losing audit.</p>
 */
@Service
public class ConflictReviewService {

    private final OperationJournalRepository journal;
    private final JdbcTemplate jdbc;

    public ConflictReviewService(final OperationJournalRepository journal, final JdbcTemplate jdbc) {
        this.journal = Objects.requireNonNull(journal, "journal");
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    public List<OperationJournalEntry> listConflicts(final int limit) {
        final int capped = Math.max(1, Math.min(500, limit));
        return journal.findByState(OperationJournalEntry.State.CONFLICT_REVIEW, capped);
    }

    /**
     * Lists resolved journal conflicts along with the sync outcome of any
     * superseding re-journaled operation, plus resolved workflow conflicts.
     */
    public List<java.util.Map<String, Object>> listResolvedHistory(final int limit) {
        final int capped = Math.max(1, Math.min(500, limit));
        final List<java.util.Map<String, Object>> rows = new java.util.ArrayList<>();
        rows.addAll(jdbc.query(
                "SELECT j.operation_id, j.entity_type, j.entity_ref, j.state, "
              + "       j.resolved_at, j.resolution_rationale, "
              + "       u.username AS resolved_by_name, "
              + "       (SELECT s.state FROM der.operation_journal s "
              + "         WHERE s.supersedes = j.operation_id "
              + "         ORDER BY s.created_at DESC LIMIT 1) AS follow_up_state, "
              + "       (SELECT s.operation_id FROM der.operation_journal s "
              + "         WHERE s.supersedes = j.operation_id "
              + "         ORDER BY s.created_at DESC LIMIT 1) AS follow_up_op_id "
              + "  FROM der.operation_journal j "
              + "  LEFT JOIN der.edge_user u ON u.user_id = j.resolved_by "
              + " WHERE j.resolved_at IS NOT NULL "
              + " ORDER BY j.resolved_at DESC LIMIT ?",
                (rs, i) -> {
                    final java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
                    m.put("source", "SYNC");
                    m.put("id", rs.getObject("operation_id").toString());
                    m.put("entityType", rs.getString("entity_type"));
                    m.put("entityRef", rs.getString("entity_ref"));
                    m.put("resolutionOutcome", rs.getString("state"));
                    m.put("rationale", rs.getString("resolution_rationale"));
                    m.put("resolvedBy", rs.getString("resolved_by_name"));
                    final java.sql.Timestamp ts = rs.getTimestamp("resolved_at");
                    m.put("resolvedAt", ts == null ? null : ts.toInstant().toString());
                    m.put("followUpState", rs.getString("follow_up_state"));
                    final Object fId = rs.getObject("follow_up_op_id");
                    m.put("followUpOperationId", fId == null ? null : fId.toString());
                    return m;
                }, capped));
        try {
            rows.addAll(jdbc.query(
                    "SELECT c.conflict_id, c.run_id, c.category, c.identity_key, "
                  + "       c.status, c.resolution_strategy, c.resolved_at, "
                  + "       u.username AS resolved_by_name "
                  + "  FROM der.workflow_conflict c "
                  + "  LEFT JOIN der.edge_user u ON u.user_id = c.resolved_by "
                  + " WHERE c.status <> 'PENDING_REVIEW' "
                  + " ORDER BY COALESCE(c.resolved_at, c.detected_at) DESC LIMIT ?",
                    (rs, i) -> {
                        final java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
                        m.put("source", "WORKFLOW");
                        m.put("id", rs.getObject("conflict_id").toString());
                        final Object runId = rs.getObject("run_id");
                        m.put("runId", runId == null ? null : runId.toString());
                        m.put("entityType", rs.getString("category"));
                        m.put("entityRef", rs.getString("identity_key"));
                        m.put("resolutionOutcome", rs.getString("status"));
                        m.put("rationale", rs.getString("resolution_strategy"));
                        m.put("resolvedBy", rs.getString("resolved_by_name"));
                        final java.sql.Timestamp ts = rs.getTimestamp("resolved_at");
                        m.put("resolvedAt", ts == null ? null : ts.toInstant().toString());
                        m.put("followUpState", "WORKFLOW_COMPILED");
                        m.put("followUpOperationId", null);
                        return m;
                    }, capped));
        } catch (Exception ignored) {
            // Defensive if workflow_conflict table is absent in stripped test DBs.
        }
        rows.sort((a, b) -> {
            final String ta = a.get("resolvedAt") == null ? "" : String.valueOf(a.get("resolvedAt"));
            final String tb = b.get("resolvedAt") == null ? "" : String.valueOf(b.get("resolvedAt"));
            return tb.compareTo(ta);
        });
        return rows.size() > capped ? rows.subList(0, capped) : rows;
    }

    /** Returns persisted conflict resolution policies from der.admin_setting, or defaults. */
    public java.util.Map<String, Object> getPolicies(
            final com.fasterxml.jackson.databind.ObjectMapper mapper) {
        final java.util.Map<String, Object> defaults = defaultPolicies();
        try {
            final List<String> found = jdbc.query(
                    "SELECT value::text FROM der.admin_setting WHERE key = 'conflict.policies'",
                    (rs, i) -> rs.getString(1));
            if (!found.isEmpty() && found.get(0) != null) {
                @SuppressWarnings("unchecked")
                final java.util.Map<String, Object> saved =
                        mapper.readValue(found.get(0), java.util.Map.class);
                defaults.putAll(saved);
            }
        } catch (Exception ignored) {
            // Fall back to defaults cleanly.
        }
        return defaults;
    }

    /** Persists conflict resolution policies into der.admin_setting. */
    @Transactional
    public java.util.Map<String, Object> savePolicies(
            final java.util.Map<String, Object> body,
            final UUID updatedBy,
            final com.fasterxml.jackson.databind.ObjectMapper mapper) {
        final java.util.Map<String, Object> merged = defaultPolicies();
        if (body != null) {
            if (body.get("domains") instanceof java.util.Map<?, ?> dm) {
                final java.util.Map<String, String> cleanDomains = new java.util.LinkedHashMap<>();
                @SuppressWarnings("unchecked")
                final java.util.Map<String, String> defDomains =
                        (java.util.Map<String, String>) merged.get("domains");
                cleanDomains.putAll(defDomains);
                dm.forEach((k, v) -> {
                    if (k != null && v != null) {
                        cleanDomains.put(String.valueOf(k), String.valueOf(v));
                    }
                });
                merged.put("domains", cleanDomains);
            }
            if (body.get("autoRejournalOnResolve") instanceof Boolean b) {
                merged.put("autoRejournalOnResolve", b);
            }
            if (body.get("requireRationale") instanceof Boolean b) {
                merged.put("requireRationale", b);
            }
            if (body.get("maxRetriesBeforeReview") instanceof Number n) {
                merged.put("maxRetriesBeforeReview", Math.max(1, Math.min(20, n.intValue())));
            }
        }
        try {
            final String json = mapper.writeValueAsString(merged);
            jdbc.update(
                    "INSERT INTO der.admin_setting (key, value, updated_by, updated_at) "
                  + "VALUES ('conflict.policies', CAST(? AS jsonb), ?, now()) "
                  + "ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value, "
                  + "updated_by = EXCLUDED.updated_by, updated_at = now()",
                    json, updatedBy);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to persist conflict policies: " + ex.getMessage(), ex);
        }
        return merged;
    }

    private static java.util.Map<String, Object> defaultPolicies() {
        final java.util.Map<String, String> domains = new java.util.LinkedHashMap<>();
        domains.put("AGGREGATE_DATA_VALUE", "MANUAL_REVIEW");
        domains.put("EVENT", "MANUAL_REVIEW");
        domains.put("TRACKED_ENTITY", "FIELD_LEVEL_MERGE");
        domains.put("ENROLLMENT", "MANUAL_REVIEW");
        domains.put("WORKFLOW_CONTRIBUTION", "MANUAL_REVIEW");
        final java.util.Map<String, Object> out = new java.util.LinkedHashMap<>();
        out.put("domains", domains);
        out.put("autoRejournalOnResolve", true);
        out.put("requireRationale", true);
        out.put("maxRetriesBeforeReview", 5);
        return out;
    }

    @Transactional
    public Optional<OperationJournalEntry> resolve(final UUID operationId, final Outcome outcome,
                                                    final UUID resolver, final String rationale) {
        Objects.requireNonNull(operationId, "operationId");
        Objects.requireNonNull(outcome, "outcome");
        final Optional<OperationJournalEntry> existing = journal.findById(operationId);
        if (existing.isEmpty()) {
            return Optional.empty();
        }
        if (existing.get().state() != OperationJournalEntry.State.CONFLICT_REVIEW) {
            throw new IllegalStateException("operation " + operationId
                    + " is not in CONFLICT_REVIEW (current=" + existing.get().state() + ")");
        }
        jdbc.update("UPDATE der.operation_journal SET state = ?, resolved_at = now(), "
                        + "resolved_by = ?, resolution_rationale = ?, updated_at = now() "
                        + "WHERE operation_id = ?",
                outcome.toTerminal().name(), resolver, rationale, operationId);
        return journal.findById(operationId);
    }

    @Transactional
    public Optional<OperationJournalEntry> reJournal(final UUID operationId, final UUID resolver) {
        Objects.requireNonNull(operationId, "operationId");
        final Optional<OperationJournalEntry> existing = journal.findById(operationId);
        if (existing.isEmpty()) {
            return Optional.empty();
        }
        final OperationJournalEntry original = existing.get();
        final UUID newId = UUID.randomUUID();
        jdbc.update("INSERT INTO der.operation_journal (operation_id, entity_type, entity_ref, "
                        + "payload_json, state, attempt_count, submitted_by, created_at, updated_at, "
                        + "supersedes) VALUES (?, ?, ?, CAST(? AS jsonb), 'PENDING', 0, ?, now(), now(), ?)",
                newId, original.entityType().name(), original.entityRef(),
                original.payload() == null ? "{}" : original.payload().toString(),
                resolver, operationId);
        return journal.findById(newId);
    }

    public enum Outcome {
        ACCEPTED(OperationJournalEntry.State.CENTRAL_ACCEPTED),
        REJECTED(OperationJournalEntry.State.CENTRAL_REJECTED);

        private final OperationJournalEntry.State terminal;

        Outcome(final OperationJournalEntry.State terminal) {
            this.terminal = terminal;
        }

        OperationJournalEntry.State toTerminal() {
            return terminal;
        }
    }
}
