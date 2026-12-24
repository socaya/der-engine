package ug.ac.mak.der.data.merge;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * ADR-0042 Phase B -- the policy-class dispatcher consulted by
 * {@link ug.ac.mak.der.network.peer.PeerOperationsController} on every
 * peer-operation ingest.
 *
 * <p>Contract is deliberately narrow so later phases can extend it
 * without touching the controller: the controller hands the
 * dispatcher the entity type + hint bundle, the dispatcher answers
 * one of three outcomes via {@link LwwOutcome}.</p>
 *
 * <p>Phase B supports {@link MergePolicyClass#LWW} only. MANUAL
 * falls through to {@link LwwOutcome#MANUAL_FALLBACK} so the
 * controller keeps its pre-ADR-0042 insert-as-PENDING path.
 * COMMUTATIVE arrives in Phase C.</p>
 */
@Component
public class MergeDispatcher {

    private static final Logger LOG = LoggerFactory.getLogger(MergeDispatcher.class);

    private final MergePolicyRepository policies;
    private final LogicalHeadRepository heads;
    private final HistoricDivergenceRepository history;

    public MergeDispatcher(final MergePolicyRepository policies,
                             final LogicalHeadRepository heads,
                             final HistoricDivergenceRepository history) {
        this.policies = Objects.requireNonNull(policies, "policies");
        this.heads = Objects.requireNonNull(heads, "heads");
        this.history = Objects.requireNonNull(history, "history");
    }

    /**
     * Classify an incoming operation and record LWW winner /
     * displacement as needed.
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

        if (cls != MergePolicyClass.LWW || hint == null
                || hint.logicalKey() == null || hint.clientTimestamp() == null) {
            return LwwOutcome.manualFallback(
                    "entity-type class " + cls + " / hint absent -> MANUAL fallback");
        }

        final Optional<LogicalHeadRepository.Head> existing = heads.find(hint.logicalKey());
        if (existing.isEmpty()) {
            // First writer for this logical key -- establish head.
            heads.upsert(hint.logicalKey(), candidateOperationId, entityType, hint.clientTimestamp());
            return LwwOutcome.insertAndSetHead();
        }

        final LogicalHeadRepository.Head head = existing.get();
        final int cmp = hint.clientTimestamp().compareTo(head.clientTimestamp());
        if (cmp < 0
                || (cmp == 0 && candidateOperationId.toString()
                        .compareTo(head.operationId().toString()) <= 0)) {
            // Incoming is older (or same timestamp but tie-break says existing wins).
            // Discard. No write to historic_divergence -- we don't persist losers
            // that never made it past the gate, only displacements of prior heads.
            LOG.debug("LWW discard: logicalKey={} incoming={} ts={} head={} headTs={}",
                    hint.logicalKey(), candidateOperationId, hint.clientTimestamp(),
                    head.operationId(), head.clientTimestamp());
            return LwwOutcome.discarded(
                    "incoming clientTimestamp " + hint.clientTimestamp()
                    + " not newer than head " + head.clientTimestamp());
        }

        // Incoming wins. Record the previous head as displaced + install the new one.
        history.recordDisplacement(
                hint.logicalKey(),
                head.operationId(),
                candidateOperationId,
                Instant.now());
        heads.upsert(hint.logicalKey(), candidateOperationId, entityType, hint.clientTimestamp());
        return LwwOutcome.insertAndDisplaced(head.operationId());
    }

    /** Parsed subset of the {@code body.mergeHint} field the controller hands us. */
    public record MergeHint(
            String logicalKey,
            Instant clientTimestamp,
            Integer prevRevision) {

        /** Lightweight parser so controllers don't have to know the exact shape.
         *  Returns null when the raw map is missing / malformed -- caller treats
         *  that as absent hint and falls through to MANUAL. */
        public static MergeHint parse(final Map<?, ?> raw) {
            if (raw == null) {
                return null;
            }
            final Object lk = raw.get("logicalKey");
            final Object ts = raw.get("clientTimestamp");
            if (lk == null || ts == null) {
                return null;
            }
            try {
                final Instant parsed = Instant.parse(String.valueOf(ts));
                final Object rev = raw.get("prevRevision");
                final Integer prev = (rev instanceof Number n) ? n.intValue() : null;
                return new MergeHint(String.valueOf(lk), parsed, prev);
            } catch (Exception ex) {
                return null;
            }
        }
    }

    /** Dispatch result. The controller reads {@link Kind} to pick its
     *  insert / discard path + feeds {@link #displacedOperationId} into
     *  the audit event when present. */
    public record LwwOutcome(Kind kind, String reason, UUID displacedOperationId) {

        public enum Kind { INSERT_AND_SET_HEAD, INSERT_AND_DISPLACED, DISCARDED, MANUAL_FALLBACK }

        static LwwOutcome insertAndSetHead() {
            return new LwwOutcome(Kind.INSERT_AND_SET_HEAD, null, null);
        }
        static LwwOutcome insertAndDisplaced(final UUID displaced) {
            return new LwwOutcome(Kind.INSERT_AND_DISPLACED, null, displaced);
        }
        static LwwOutcome discarded(final String reason) {
            return new LwwOutcome(Kind.DISCARDED, reason, null);
        }
        static LwwOutcome manualFallback(final String reason) {
            return new LwwOutcome(Kind.MANUAL_FALLBACK, reason, null);
        }
    }
}
