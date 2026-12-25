package ug.ac.mak.der.data.merge;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * ADR-0042 Phases B + C -- the policy-class dispatcher consulted by
 * {@link ug.ac.mak.der.network.peer.PeerOperationsController} on every
 * peer-operation ingest.
 *
 * <p>Contract is deliberately narrow so later phases can extend it
 * without touching the controller: the controller hands the
 * dispatcher the entity type + hint bundle, the dispatcher answers
 * one of the outcomes via {@link LwwOutcome}.</p>
 *
 * <p>Phase B supports {@link MergePolicyClass#LWW}. Phase C adds
 * {@link MergePolicyClass#COMMUTATIVE} for numeric aggregates. MANUAL
 * (default) returns {@link LwwOutcome.Kind#MANUAL_FALLBACK} so the
 * controller keeps its pre-ADR-0042 insert-as-PENDING path.</p>
 */
@Component
public class MergeDispatcher {

    private static final Logger LOG = LoggerFactory.getLogger(MergeDispatcher.class);

    private final MergePolicyRepository policies;
    private final LogicalHeadRepository heads;
    private final HistoricDivergenceRepository history;
    private final CommutativeHeadRepository commutative;
    private final MergeProvenanceRepository provenance;

    public MergeDispatcher(final MergePolicyRepository policies,
                             final LogicalHeadRepository heads,
                             final HistoricDivergenceRepository history,
                             final CommutativeHeadRepository commutative,
                             final MergeProvenanceRepository provenance) {
        this.policies = Objects.requireNonNull(policies, "policies");
        this.heads = Objects.requireNonNull(heads, "heads");
        this.history = Objects.requireNonNull(history, "history");
        this.commutative = Objects.requireNonNull(commutative, "commutative");
        this.provenance = Objects.requireNonNull(provenance, "provenance");
    }

    /**
     * Classify an incoming operation and apply merge-class side-effects.
     *
     * @param entityType  from {@code OperationJournalEntry.EntityType}
     * @param hint        parsed body.mergeHint; may be null when the
     *                    sender predates ADR-0042
     * @param candidateOperationId  the {@code operationId} the controller
     *                              would otherwise persist for this
     *                              incoming operation
     * @return next action for the controller
     */
    public LwwOutcome classify(final String entityType,
                                 final MergeHint hint,
                                 final UUID candidateOperationId) {
        if (entityType == null || candidateOperationId == null) {
            return LwwOutcome.manualFallback("missing entityType or operationId");
        }
        final MergePolicyClass cls = policies.classFor(entityType);
        if (cls == MergePolicyClass.LWW) {
            return classifyLww(entityType, hint, candidateOperationId);
        }
        if (cls == MergePolicyClass.COMMUTATIVE) {
            return classifyCommutative(entityType, hint, candidateOperationId);
        }
        return LwwOutcome.manualFallback("entity-type class " + cls + " -> MANUAL fallback");
    }

    // ------- LWW -------

    private LwwOutcome classifyLww(final String entityType,
                                     final MergeHint hint,
                                     final UUID candidateOperationId) {
        if (hint == null || hint.logicalKey() == null || hint.clientTimestamp() == null) {
            return LwwOutcome.manualFallback("LWW requires logicalKey + clientTimestamp");
        }
        final Optional<LogicalHeadRepository.Head> existing = heads.find(hint.logicalKey());
        if (existing.isEmpty()) {
            heads.upsert(hint.logicalKey(), candidateOperationId, entityType, hint.clientTimestamp());
            return LwwOutcome.insertAndSetHead();
        }
        final LogicalHeadRepository.Head head = existing.get();
        final int cmp = hint.clientTimestamp().compareTo(head.clientTimestamp());
        if (cmp < 0
                || (cmp == 0 && candidateOperationId.toString()
                        .compareTo(head.operationId().toString()) <= 0)) {
            LOG.debug("LWW discard: logicalKey={} incoming={} ts={} head={} headTs={}",
                    hint.logicalKey(), candidateOperationId, hint.clientTimestamp(),
                    head.operationId(), head.clientTimestamp());
            return LwwOutcome.discarded(
                    "incoming clientTimestamp " + hint.clientTimestamp()
                    + " not newer than head " + head.clientTimestamp());
        }
        history.recordDisplacement(
                hint.logicalKey(),
                head.operationId(),
                candidateOperationId,
                Instant.now());
        heads.upsert(hint.logicalKey(), candidateOperationId, entityType, hint.clientTimestamp());
        return LwwOutcome.insertAndDisplaced(head.operationId());
    }

    // ------- COMMUTATIVE -------

    private LwwOutcome classifyCommutative(final String entityType,
                                              final MergeHint hint,
                                              final UUID candidateOperationId) {
        if (hint == null || hint.logicalKey() == null || hint.numericValue() == null) {
            return LwwOutcome.manualFallback(
                    "COMMUTATIVE requires logicalKey + numericValue");
        }
        final BigDecimal contribution = hint.numericValue();
        // Fold into the running total + stamp the contributor.
        final CommutativeHeadRepository.FoldResult folded =
                commutative.fold(hint.logicalKey(), entityType, contribution, candidateOperationId);
        provenance.record(
                candidateOperationId,
                candidateOperationId,  // self-source (controller passes same id for fresh contributors)
                Map.of(
                        "value", contribution,
                        "clientTimestamp",
                            hint.clientTimestamp() == null ? null : hint.clientTimestamp().toString()),
                Instant.now());
        LOG.debug("COMMUTATIVE fold: logicalKey={} contribution={} runningSum={} contributors={}",
                hint.logicalKey(), contribution,
                folded.runningSum(), folded.contributorCount());
        return LwwOutcome.insertAndSummed(folded.runningSum(), folded.contributorCount());
    }

    /** Parsed subset of the {@code body.mergeHint} field the controller hands us. */
    public record MergeHint(
            String logicalKey,
            Instant clientTimestamp,
            Integer prevRevision,
            BigDecimal numericValue) {

        /** Backwards-compatible constructor for callers that predate Phase C. */
        public MergeHint(final String logicalKey,
                           final Instant clientTimestamp,
                           final Integer prevRevision) {
            this(logicalKey, clientTimestamp, prevRevision, null);
        }

        /** Lightweight parser so controllers don't have to know the exact shape.
         *  Returns null when the raw map is missing / malformed -- caller treats
         *  that as absent hint and falls through to MANUAL. */
        public static MergeHint parse(final Map<?, ?> raw) {
            if (raw == null) {
                return null;
            }
            final Object lk = raw.get("logicalKey");
            final Object ts = raw.get("clientTimestamp");
            if (lk == null) {
                return null;
            }
            try {
                final Instant parsed = ts == null ? null : Instant.parse(String.valueOf(ts));
                final Object rev = raw.get("prevRevision");
                final Integer prev = (rev instanceof Number n) ? n.intValue() : null;
                final Object value = raw.get("numericValue");
                final BigDecimal numeric = toBigDecimal(value);
                // Pre-Phase-C LWW required clientTimestamp; retain that
                // guarantee for LWW consumers by returning null here too.
                // COMMUTATIVE paths tolerate a missing timestamp (they
                // only need logicalKey + numericValue).
                if (parsed == null && numeric == null) {
                    return null;
                }
                return new MergeHint(String.valueOf(lk), parsed, prev, numeric);
            } catch (Exception ex) {
                return null;
            }
        }

        private static BigDecimal toBigDecimal(final Object v) {
            if (v == null) {
                return null;
            }
            if (v instanceof BigDecimal bd) {
                return bd;
            }
            if (v instanceof Number n) {
                return new BigDecimal(n.toString());
            }
            try {
                return new BigDecimal(String.valueOf(v));
            } catch (NumberFormatException ex) {
                return null;
            }
        }
    }

    /** Dispatch result. The controller reads {@link Kind} to pick its
     *  insert / discard path; {@link #displacedOperationId} is set for
     *  INSERT_AND_DISPLACED; {@link #runningSum} + {@link #contributorCount}
     *  are set for INSERT_AND_SUMMED. */
    public record LwwOutcome(Kind kind, String reason, UUID displacedOperationId,
                               BigDecimal runningSum, Integer contributorCount) {

        public enum Kind {
            INSERT_AND_SET_HEAD,
            INSERT_AND_DISPLACED,
            INSERT_AND_SUMMED,
            DISCARDED,
            MANUAL_FALLBACK,
        }

        static LwwOutcome insertAndSetHead() {
            return new LwwOutcome(Kind.INSERT_AND_SET_HEAD, null, null, null, null);
        }
        static LwwOutcome insertAndDisplaced(final UUID displaced) {
            return new LwwOutcome(Kind.INSERT_AND_DISPLACED, null, displaced, null, null);
        }
        static LwwOutcome insertAndSummed(final BigDecimal sum, final int count) {
            return new LwwOutcome(Kind.INSERT_AND_SUMMED, null, null, sum, count);
        }
        static LwwOutcome discarded(final String reason) {
            return new LwwOutcome(Kind.DISCARDED, reason, null, null, null);
        }
        static LwwOutcome manualFallback(final String reason) {
            return new LwwOutcome(Kind.MANUAL_FALLBACK, reason, null, null, null);
        }
    }
}
