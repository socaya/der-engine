package ug.ac.mak.der.sync.policy;

/**
 * Conflict-isolation mode for bulk DHIS2 batches.
 *
 * <ul>
 *   <li>{@link #PARTIAL} — DHIS2 {@code atomicMode=OBJECT}; valid records in
 *       a chunk are committed while invalid/conflicting records are isolated
 *       per {@code operationId} into {@code CONFLICT_REVIEW}.</li>
 *   <li>{@link #ALL} — DHIS2 {@code atomicMode=ALL}; any error rolls back the
 *       entire chunk.</li>
 * </ul>
 */
public enum SyncBulkAtomicMode {
    PARTIAL,
    ALL
}
