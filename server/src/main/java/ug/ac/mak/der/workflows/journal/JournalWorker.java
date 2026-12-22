package ug.ac.mak.der.workflows.journal;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import ug.ac.mak.der.metadata.MetadataDriftDetector;
import ug.ac.mak.der.metadata.MetadataDriftDetector.DriftReport;
import ug.ac.mak.der.network.CentralReachabilityGate;
import ug.ac.mak.der.management.monitoring.DerMetrics;
import ug.ac.mak.der.security.AuditEvent;
import ug.ac.mak.der.security.SecurityAuditRepository;
import ug.ac.mak.der.sync.policy.SyncBulkAtomicMode;
import ug.ac.mak.der.sync.policy.SyncPolicy;
import ug.ac.mak.der.sync.policy.SyncPolicyService;
import ug.ac.mak.der.workflows.aggregate.OperationJournalEntry;
import ug.ac.mak.der.workflows.aggregate.OperationJournalRepository;

/**
 * Drains PENDING {@code operation_journal} rows to central. ADR-0010.
 */
@Service
public class JournalWorker {

    private static final Logger LOG = LoggerFactory.getLogger(JournalWorker.class);

    private final OperationJournalRepository journal;
    private final JournalPublisher publisher;
    private final JdbcTemplate jdbc;
    private final JournalWorkerConfig.JournalWorkerSettings settings;
    private final CentralReachabilityGate reachability;
    private final DerMetrics metrics;
    /** SM-2 — optional. If null (tests that don't wire the policy
     *  beans) the worker behaves as pre-policy: all entity types
     *  drain. */
    private SyncPolicyService syncPolicy;
    private BulkAggregatePublisher bulkAggregatePublisher;
    private BulkTrackerPublisher bulkTrackerPublisher;
    private UncertainOutcomeResolver uncertainOutcomeResolver;
    private volatile int skippedUnreachableTotal;
    private volatile int skippedPausedTotal;

    private volatile Instant lastTick;
    private volatile int lastBatchSize;

    public JournalWorker(final OperationJournalRepository journal,
                          final JournalPublisher publisher,
                          final JdbcTemplate jdbc,
                          final JournalWorkerConfig.JournalWorkerSettings settings,
                          final CentralReachabilityGate reachability,
                          final DerMetrics metrics) {
        this.journal = Objects.requireNonNull(journal, "journal");
        this.publisher = Objects.requireNonNull(publisher, "publisher");
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.reachability = Objects.requireNonNull(reachability, "reachability");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setSyncPolicy(final SyncPolicyService syncPolicy) {
        this.syncPolicy = syncPolicy;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setBulkAggregatePublisher(final BulkAggregatePublisher bulkAggregatePublisher) {
        this.bulkAggregatePublisher = bulkAggregatePublisher;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setBulkTrackerPublisher(final BulkTrackerPublisher bulkTrackerPublisher) {
        this.bulkTrackerPublisher = bulkTrackerPublisher;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setUncertainOutcomeResolver(final UncertainOutcomeResolver resolver) {
        this.uncertainOutcomeResolver = resolver;
    }

    /** FR-05-10/11 — metadata drift guard. Optional; when unwired
     *  the worker behaves as pre-FR-05-11 (no guard). */
    private MetadataDriftDetector driftDetector;
    private SecurityAuditRepository audit;
    private boolean driftGuardEnabled = true;
    private volatile int driftQuarantinedTotal;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setDriftDetector(final MetadataDriftDetector driftDetector) {
        this.driftDetector = driftDetector;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setAuditRepository(final SecurityAuditRepository audit) {
        this.audit = audit;
    }

    @org.springframework.beans.factory.annotation.Value(
            "${der.journal.drift-guard.enabled:true}")
    public void setDriftGuardEnabled(final boolean driftGuardEnabled) {
        this.driftGuardEnabled = driftGuardEnabled;
    }

    public int driftQuarantinedTotal() {
        return driftQuarantinedTotal;
    }

    public DrainOutcome drainBatch() {
        return drainBatch(false);
    }

    public DrainOutcome drainBatch(final boolean manualTrigger) {
        lastTick = Instant.now();
        if (!settings.enabled().get()) {
            lastBatchSize = 0;
            return new DrainOutcome(0, 0, 0, 0, 0, Map.of(), List.of(), "disabled");
        }
        /* Phase 08 — reachability gate. When central is OFFLINE,
         * short-circuit before building a batch so we don't march
         * dozens of PENDING rows through IN_FLIGHT → RETRYABLE each
         * tick, inflating attempt counts for the duration of the
         * outage. Operators and metrics see "skipped: unreachable"
         * instead of noise. */
        if (!reachability.shouldDrain()) {
            lastBatchSize = 0;
            skippedUnreachableTotal++;
            return new DrainOutcome(0, 0, 0, 0, 0, Map.of(), List.of(),
                    "skipped: central unreachable");
        }
        if (uncertainOutcomeResolver != null) {
            uncertainOutcomeResolver.resolveAll(settings.batchSize());
        }
        final List<OperationJournalEntry> pending =
                journal.findPendingReadyToDrain(settings.batchSize());
        lastBatchSize = pending.size();
        final int[] counters = new int[4]; // [accepted, rejected, retryable, conflicts]
        final Map<String, Integer> byType = new LinkedHashMap<>();
        final List<UUID> operationIds = new ArrayList<>();

        final List<OperationJournalEntry> bulkAggregates = new ArrayList<>();
        final List<OperationJournalEntry> bulkCompletions = new ArrayList<>();
        final List<OperationJournalEntry> bulkEvents = new ArrayList<>();
        final List<OperationJournalEntry> bulkTracker = new ArrayList<>();
        final List<OperationJournalEntry> singleEntries = new ArrayList<>();

        for (final OperationJournalEntry entry : pending) {
            byType.merge(entry.entityType().name(), 1, Integer::sum);
            operationIds.add(entry.operationId());
            if (entry.state() != OperationJournalEntry.State.PENDING) {
                continue;
            }
            // SM-2 — per-entity-type PAUSED / MANUAL policy.
            // PAUSED always holds rows; MANUAL skips background scheduled ticks
            // and drains only when explicitly triggered by an operator.
            final SyncPolicyService.ResolvedPolicy effPolicy = syncPolicy == null
                    ? null : syncPolicy.effectiveFor(entry.entityType());
            if (effPolicy != null && (effPolicy.isPaused() || (!manualTrigger && effPolicy.isManual()))) {
                skippedPausedTotal++;
                continue;
            }
            // FR-05-11 — refuse to publish against metadata that's drifted locally.
            if (driftGuardEnabled && driftDetector != null) {
                final DriftReport report = driftDetector.evaluate(entry);
                if (report.hasDrift()) {
                    final String reason = "METADATA_DRIFT: " + report.summary();
                    journal.quarantine(entry.operationId(), reason);
                    driftQuarantinedTotal++;
                    counters[3]++;
                    metrics.drainOutcome("drift-quarantined");
                    if (audit != null) {
                        audit.append(new AuditEvent(
                                "METADATA_DRIFT_QUARANTINED",
                                AuditEvent.Outcome.DENIED,
                                null, null, null, null,
                                Map.of(
                                        "operationId", entry.operationId().toString(),
                                        "entityType", entry.entityType().name(),
                                        "entityRef", entry.entityRef() == null
                                                ? "" : entry.entityRef(),
                                        "summary", report.summary())),
                                Instant.now());
                    }
                    continue;
                }
            }
            flipToInFlight(entry.operationId());
            final boolean useBulk = effPolicy == null || effPolicy.isBulk();
            if (useBulk && entry.entityType() == OperationJournalEntry.EntityType.AGGREGATE_DATA_VALUE
                    && bulkAggregatePublisher != null) {
                bulkAggregates.add(entry);
            } else if (useBulk && entry.entityType() == OperationJournalEntry.EntityType.AGGREGATE_DATASET_COMPLETION
                    && bulkAggregatePublisher != null) {
                bulkCompletions.add(entry);
            } else if (useBulk && entry.entityType() == OperationJournalEntry.EntityType.EVENT
                    && bulkTrackerPublisher != null) {
                bulkEvents.add(entry);
            } else if (useBulk && isTrackerGraphType(entry.entityType())
                    && bulkTrackerPublisher != null) {
                bulkTracker.add(entry);
            } else {
                singleEntries.add(entry);
            }
        }

        // 1. Bulk Aggregate Values (POST /api/dataValueSets)
        if (!bulkAggregates.isEmpty()) {
            final SyncPolicyService.ResolvedPolicy p = syncPolicy == null
                    ? null : syncPolicy.effectiveFor(OperationJournalEntry.EntityType.AGGREGATE_DATA_VALUE);
            final int maxItems = p == null ? SyncPolicy.DEFAULT_BULK_MAX_ITEMS : p.bulkMaxItems();
            final SyncBulkAtomicMode atomic = p == null ? SyncPolicy.DEFAULT_BULK_ATOMIC_MODE : p.bulkAtomicMode();
            final Map<UUID, JournalPublisher.PublishResult> results =
                    bulkAggregatePublisher.publishAggregateValues(
                            bulkAggregates, maxItems, atomic, publisher::publish);
            applyBulkResults(bulkAggregates, results, counters);
        }

        // 2. Bulk Dataset Completions (POST /api/completeDataSetRegistrations) — after values land
        if (!bulkCompletions.isEmpty()) {
            final SyncPolicyService.ResolvedPolicy p = syncPolicy == null
                    ? null : syncPolicy.effectiveFor(OperationJournalEntry.EntityType.AGGREGATE_DATASET_COMPLETION);
            final int maxItems = p == null ? SyncPolicy.DEFAULT_BULK_MAX_ITEMS : p.bulkMaxItems();
            final Map<UUID, JournalPublisher.PublishResult> results =
                    bulkAggregatePublisher.publishCompletions(
                            bulkCompletions, maxItems, publisher::publish);
            applyBulkResults(bulkCompletions, results, counters);
        }

        // 3. Bulk Single Events (POST /api/tracker?async=false)
        if (!bulkEvents.isEmpty()) {
            final SyncPolicyService.ResolvedPolicy p = syncPolicy == null
                    ? null : syncPolicy.effectiveFor(OperationJournalEntry.EntityType.EVENT);
            final int maxItems = p == null ? SyncPolicy.DEFAULT_TRACKER_BULK_MAX_ITEMS : p.bulkMaxItems();
            final SyncBulkAtomicMode atomic = p == null ? SyncPolicy.DEFAULT_BULK_ATOMIC_MODE : p.bulkAtomicMode();
            final Map<UUID, JournalPublisher.PublishResult> results =
                    bulkTrackerPublisher.publishBulk(
                            bulkEvents, maxItems, atomic, publisher::publish);
            applyBulkResults(bulkEvents, results, counters);
        }

        // 4. Unified Bulk Tracker Graph (TEI + Enrollment + Stage Events + Notes + Relationships)
        if (!bulkTracker.isEmpty()) {
            final SyncPolicyService.ResolvedPolicy p = syncPolicy == null
                    ? null : syncPolicy.effectiveFor(OperationJournalEntry.EntityType.TRACKED_ENTITY);
            final int maxItems = p == null ? SyncPolicy.DEFAULT_TRACKER_BULK_MAX_ITEMS : p.bulkMaxItems();
            final SyncBulkAtomicMode atomic = p == null ? SyncPolicy.DEFAULT_BULK_ATOMIC_MODE : p.bulkAtomicMode();
            final Map<UUID, JournalPublisher.PublishResult> results =
                    bulkTrackerPublisher.publishBulk(
                            bulkTracker, maxItems, atomic, publisher::publish);
            applyBulkResults(bulkTracker, results, counters);
        }

        // 5. Legacy SINGLE dispatch (when policy sets SINGLE or bulk publishers unwired)
        for (final OperationJournalEntry entry : singleEntries) {
            final JournalPublisher.PublishResult result = publisher.publish(entry);
            applyPublishOutcome(entry, result, counters);
        }

        return new DrainOutcome(pending.size(), counters[0], counters[1], counters[2], counters[3],
                Map.copyOf(byType), List.copyOf(operationIds), null);
    }

    private static boolean isTrackerGraphType(final OperationJournalEntry.EntityType t) {
        return switch (t) {
            case TRACKED_ENTITY, ENROLLMENT, PROGRAM_STAGE_EVENT, ENROLMENT_NOTE, RELATIONSHIP -> true;
            default -> false;
        };
    }

    private void applyBulkResults(
            final List<OperationJournalEntry> entries,
            final Map<UUID, JournalPublisher.PublishResult> results,
            final int[] counters) {
        for (final OperationJournalEntry entry : entries) {
            final JournalPublisher.PublishResult res = results.getOrDefault(
                    entry.operationId(),
                    new JournalPublisher.PublishResult(-1, "missing bulk outcome",
                            JournalPublisher.TerminalState.RETRYABLE));
            applyPublishOutcome(entry, res, counters);
        }
    }

    private void applyPublishOutcome(
            final OperationJournalEntry entry,
            final JournalPublisher.PublishResult result,
            final int[] counters) {
        switch (result.terminal()) {
            case ACCEPTED -> {
                terminal(entry.operationId(), OperationJournalEntry.State.CENTRAL_ACCEPTED, result);
                counters[0]++;
                metrics.drainOutcome("accepted");
            }
            case REJECTED -> {
                terminal(entry.operationId(), OperationJournalEntry.State.CENTRAL_REJECTED, result);
                counters[1]++;
                metrics.drainOutcome("rejected");
            }
            case CONFLICT -> {
                terminal(entry.operationId(), OperationJournalEntry.State.CONFLICT_REVIEW, result);
                counters[3]++;
                metrics.drainOutcome("conflict");
            }
            case UNKNOWN_OUTCOME -> {
                terminal(entry.operationId(), OperationJournalEntry.State.UNKNOWN_OUTCOME, result);
                counters[2]++;
                metrics.drainOutcome("unknown-outcome");
            }
            case RETRYABLE -> {
                retry(entry.operationId(), entry.attemptCount() + 1, result);
                counters[2]++;
                metrics.drainOutcome("retryable");
            }
            default -> throw new IllegalStateException("unknown terminal state: " + result.terminal());
        }
    }

    public Instant lastTick() {
        return lastTick;
    }

    public int lastBatchSize() {
        return lastBatchSize;
    }

    public void pause() {
        settings.enabled().set(false);
    }

    public void resume() {
        settings.enabled().set(true);
    }

    public boolean enabled() {
        return settings.enabled().get();
    }

    /** Phase 08 — count of drain ticks short-circuited because the
     *  reachability gate reported OFFLINE. Surfaced on the admin UI
     *  worker-health page + exported as a counter metric. */
    public int skippedUnreachableTotal() {
        return skippedUnreachableTotal;
    }

    /** SM-2 — count of rows skipped during drain because their
     *  effective policy is PAUSED. Exposed for admin surfaces so
     *  operators see the hold is actually being honoured. */
    public int skippedPausedTotal() {
        return skippedPausedTotal;
    }

    private void flipToInFlight(final java.util.UUID id) {
        jdbc.update("UPDATE der.operation_journal SET state = 'IN_FLIGHT', updated_at = now() "
                + "WHERE operation_id = ?", id);
    }

    private void terminal(final java.util.UUID id, final OperationJournalEntry.State state,
                           final JournalPublisher.PublishResult result) {
        jdbc.update("UPDATE der.operation_journal SET state = ?, updated_at = now(), "
                        + "last_error = ?, last_response = CAST(? AS jsonb) "
                        + "WHERE operation_id = ?",
                state.name(), result.body(), toLastResponse(result), id);
    }

    private void retry(final java.util.UUID id, final int newAttempt,
                        final JournalPublisher.PublishResult result) {
        final long backoffSeconds = computeBackoff(newAttempt);
        final Instant next = Instant.now().plusSeconds(backoffSeconds);
        jdbc.update("UPDATE der.operation_journal SET state = 'PENDING', "
                        + "attempt_count = ?, next_attempt_at = ?, last_error = ?, "
                        + "last_response = CAST(? AS jsonb), updated_at = now() "
                        + "WHERE operation_id = ?",
                newAttempt, java.sql.Timestamp.from(next), result.body(),
                toLastResponse(result), id);
    }

    long computeBackoff(final int attempt) {
        final long base = settings.backoffBaseSeconds();
        final long cap = settings.backoffCapSeconds();
        long seconds = base * (long) Math.pow(2, Math.max(0, attempt - 1));
        if (seconds <= 0 || seconds > cap) {
            seconds = cap;
        }
        final long jitter = Math.max(1L, seconds / 10L);
        return seconds + ThreadLocalRandom.current().nextLong(jitter);
    }

    private String toLastResponse(final JournalPublisher.PublishResult r) {
        return "{\"status\":" + r.status() + ",\"terminal\":\"" + r.terminal().name() + "\"}";
    }

    public record DrainOutcome(int picked, int accepted, int rejected, int retryable,
                                int conflicts, Map<String, Integer> byType,
                                List<UUID> operationIds, String note) {

        /** Legacy constructor retained for tests. byType + operationIds default to empty. */
        public DrainOutcome(final int picked, final int accepted, final int rejected,
                             final int retryable, final int conflicts, final String note) {
            this(picked, accepted, rejected, retryable, conflicts, Map.of(), List.of(), note);
        }
    }
}
