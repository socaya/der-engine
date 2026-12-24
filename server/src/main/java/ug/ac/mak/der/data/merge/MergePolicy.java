package ug.ac.mak.der.data.merge;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * ADR-0042 Phase A -- one row of {@code der.merge_policy}.
 *
 * <p>Immutable value snapshot. The {@link #appliesFilter} is the raw
 * parsed JSON object (empty map when no filter was set); Phase B+
 * code dispatches on both {@link #mergeClass} and the filter to pick
 * which incoming rows match.</p>
 *
 * @param entityType     matches the string name of
 *                       {@link ug.ac.mak.der.data.aggregate.OperationJournalEntry.EntityType}
 * @param mergeClass     one of LWW / COMMUTATIVE / MANUAL
 * @param appliesFilter  optional JSON filter further qualifying the class;
 *                       empty map when no filter is set
 * @param updatedAt      timestamp of the last modification
 * @param updatedBy      user who last touched the row; null when seeded
 *                       by the V139 migration
 */
public record MergePolicy(
        String entityType,
        MergePolicyClass mergeClass,
        Map<String, Object> appliesFilter,
        Instant updatedAt,
        UUID updatedBy) { }
