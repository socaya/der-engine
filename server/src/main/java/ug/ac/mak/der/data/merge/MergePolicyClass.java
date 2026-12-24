package ug.ac.mak.der.data.merge;

/**
 * ADR-0042 Phase A -- merge class vocabulary for the P2P conflict
 * merge protocol.
 *
 * <ul>
 *   <li>{@link #LWW} -- last-write-wins by {@code clientTimestamp}.
 *       Loser recorded in {@code historic_divergence}.</li>
 *   <li>{@link #COMMUTATIVE} -- auto-sum numeric aggregate counters.
 *       Contributors recorded in {@code merge_provenance}.</li>
 *   <li>{@link #MANUAL} -- divergent writes land in
 *       {@link ug.ac.mak.der.sync.conflict.ConflictReviewService}
 *       for operator review. Default seed in V139.</li>
 * </ul>
 */
public enum MergePolicyClass {
    LWW,
    COMMUTATIVE,
    MANUAL,
}
