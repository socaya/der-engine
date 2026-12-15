package ug.ac.mak.der.sync.policy;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A single sync-policy row. {@link #scope} is either {@code
 * "GLOBAL"} or the name of an {@link
 * ug.ac.mak.der.workflows.aggregate.OperationJournalEntry.EntityType}.
 */
public record SyncPolicy(
        String scope,
        SyncPolicyMode mode,
        String scheduleCron,
        String pausedReason,
        UUID updatedBy,
        Instant updatedAt,
        SyncDispatchMode dispatchMode,
        int bulkMaxItems,
        SyncBulkAtomicMode bulkAtomicMode
) {

    public static final SyncDispatchMode DEFAULT_DISPATCH_MODE = SyncDispatchMode.BULK;
    public static final int DEFAULT_BULK_MAX_ITEMS = 200;
    public static final int DEFAULT_TRACKER_BULK_MAX_ITEMS = 100;
    public static final int MIN_BULK_MAX_ITEMS = 10;
    public static final int MAX_BULK_MAX_ITEMS = 1000;
    public static final SyncBulkAtomicMode DEFAULT_BULK_ATOMIC_MODE = SyncBulkAtomicMode.PARTIAL;

    /** Backward-compatible constructor defaulting to BULK dispatch. */
    public SyncPolicy(
            final String scope,
            final SyncPolicyMode mode,
            final String scheduleCron,
            final String pausedReason,
            final UUID updatedBy,
            final Instant updatedAt) {
        this(scope, mode, scheduleCron, pausedReason, updatedBy, updatedAt,
                DEFAULT_DISPATCH_MODE, DEFAULT_BULK_MAX_ITEMS, DEFAULT_BULK_ATOMIC_MODE);
    }

    public SyncPolicy {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(updatedAt, "updatedAt");
        dispatchMode = dispatchMode == null ? DEFAULT_DISPATCH_MODE : dispatchMode;
        bulkAtomicMode = bulkAtomicMode == null ? DEFAULT_BULK_ATOMIC_MODE : bulkAtomicMode;
        if (bulkMaxItems < MIN_BULK_MAX_ITEMS || bulkMaxItems > MAX_BULK_MAX_ITEMS) {
            throw new IllegalArgumentException(
                    "bulkMaxItems must be between " + MIN_BULK_MAX_ITEMS
                            + " and " + MAX_BULK_MAX_ITEMS);
        }
        if (mode == SyncPolicyMode.SCHEDULED
                && (scheduleCron == null || scheduleCron.isBlank())) {
            throw new IllegalArgumentException(
                    "SCHEDULED mode requires a cron expression");
        }
        if (mode == SyncPolicyMode.PAUSED
                && (pausedReason == null || pausedReason.isBlank())) {
            throw new IllegalArgumentException(
                    "PAUSED mode requires a reason");
        }
    }
}
