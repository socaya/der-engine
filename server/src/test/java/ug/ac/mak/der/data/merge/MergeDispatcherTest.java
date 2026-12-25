package ug.ac.mak.der.data.merge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/** ADR-0042 Phase B -- verifies dispatcher outcomes. */
class MergeDispatcherTest {

    private MergeDispatcher.MergeHint hint(final String key, final String ts) {
        return new MergeDispatcher.MergeHint(key, Instant.parse(ts), null);
    }

    @Test
    void manualFallbackWhenPolicyIsManual() {
        final MergePolicyRepository policies = mock(MergePolicyRepository.class);
        final LogicalHeadRepository heads = mock(LogicalHeadRepository.class);
        final HistoricDivergenceRepository history = mock(HistoricDivergenceRepository.class);
        when(policies.classFor("AGGREGATE_DATA_VALUE")).thenReturn(MergePolicyClass.MANUAL);
        final MergeDispatcher d = new MergeDispatcher(policies, heads, history, mock(CommutativeHeadRepository.class), mock(MergeProvenanceRepository.class));

        final MergeDispatcher.LwwOutcome r = d.classify(
                "AGGREGATE_DATA_VALUE",
                hint("AGG:k1", "2026-12-25T10:00:00Z"),
                UUID.randomUUID());
        assertThat(r.kind()).isEqualTo(MergeDispatcher.LwwOutcome.Kind.MANUAL_FALLBACK);
        verify(heads, never()).upsert(any(), any(), any(), any());
    }

    @Test
    void manualFallbackWhenHintAbsent() {
        final MergePolicyRepository policies = mock(MergePolicyRepository.class);
        final LogicalHeadRepository heads = mock(LogicalHeadRepository.class);
        final HistoricDivergenceRepository history = mock(HistoricDivergenceRepository.class);
        when(policies.classFor("EVENT")).thenReturn(MergePolicyClass.LWW);
        final MergeDispatcher d = new MergeDispatcher(policies, heads, history, mock(CommutativeHeadRepository.class), mock(MergeProvenanceRepository.class));

        final MergeDispatcher.LwwOutcome r = d.classify("EVENT", null, UUID.randomUUID());
        assertThat(r.kind()).isEqualTo(MergeDispatcher.LwwOutcome.Kind.MANUAL_FALLBACK);
    }

    @Test
    void insertAndSetHeadWhenLogicalKeyIsFresh() {
        final MergePolicyRepository policies = mock(MergePolicyRepository.class);
        final LogicalHeadRepository heads = mock(LogicalHeadRepository.class);
        final HistoricDivergenceRepository history = mock(HistoricDivergenceRepository.class);
        when(policies.classFor("EVENT")).thenReturn(MergePolicyClass.LWW);
        when(heads.find("EVENT:event-1")).thenReturn(Optional.empty());

        final MergeDispatcher d = new MergeDispatcher(policies, heads, history, mock(CommutativeHeadRepository.class), mock(MergeProvenanceRepository.class));
        final UUID opId = UUID.randomUUID();
        final MergeDispatcher.LwwOutcome r = d.classify(
                "EVENT",
                hint("EVENT:event-1", "2026-12-25T10:00:00Z"),
                opId);

        assertThat(r.kind()).isEqualTo(MergeDispatcher.LwwOutcome.Kind.INSERT_AND_SET_HEAD);
        verify(heads).upsert(eq("EVENT:event-1"), eq(opId), eq("EVENT"),
                eq(Instant.parse("2026-12-25T10:00:00Z")));
        verify(history, never()).recordDisplacement(any(), any(), any(), any());
    }

    @Test
    void insertAndDisplacesExistingHeadWhenIncomingIsNewer() {
        final MergePolicyRepository policies = mock(MergePolicyRepository.class);
        final LogicalHeadRepository heads = mock(LogicalHeadRepository.class);
        final HistoricDivergenceRepository history = mock(HistoricDivergenceRepository.class);
        when(policies.classFor("TRACKED_ENTITY")).thenReturn(MergePolicyClass.LWW);
        final UUID oldOp = UUID.randomUUID();
        when(heads.find("TEI:abc:addr")).thenReturn(Optional.of(
                new LogicalHeadRepository.Head(
                        "TEI:abc:addr", oldOp, "TRACKED_ENTITY",
                        Instant.parse("2026-12-25T10:00:00Z"),
                        Instant.parse("2026-12-25T10:00:00Z"))));

        final MergeDispatcher d = new MergeDispatcher(policies, heads, history, mock(CommutativeHeadRepository.class), mock(MergeProvenanceRepository.class));
        final UUID newOp = UUID.randomUUID();
        final MergeDispatcher.LwwOutcome r = d.classify(
                "TRACKED_ENTITY",
                hint("TEI:abc:addr", "2026-12-25T11:00:00Z"),
                newOp);

        assertThat(r.kind()).isEqualTo(MergeDispatcher.LwwOutcome.Kind.INSERT_AND_DISPLACED);
        assertThat(r.displacedOperationId()).isEqualTo(oldOp);
        verify(history).recordDisplacement(eq("TEI:abc:addr"), eq(oldOp), eq(newOp), any());
        verify(heads).upsert(eq("TEI:abc:addr"), eq(newOp), eq("TRACKED_ENTITY"),
                eq(Instant.parse("2026-12-25T11:00:00Z")));
    }

    @Test
    void discardsWhenIncomingIsOlderThanHead() {
        final MergePolicyRepository policies = mock(MergePolicyRepository.class);
        final LogicalHeadRepository heads = mock(LogicalHeadRepository.class);
        final HistoricDivergenceRepository history = mock(HistoricDivergenceRepository.class);
        when(policies.classFor("ENROLLMENT")).thenReturn(MergePolicyClass.LWW);
        when(heads.find("ENROL:enrol-1")).thenReturn(Optional.of(
                new LogicalHeadRepository.Head(
                        "ENROL:enrol-1", UUID.randomUUID(), "ENROLLMENT",
                        Instant.parse("2026-12-25T11:00:00Z"),
                        Instant.parse("2026-12-25T11:00:00Z"))));

        final MergeDispatcher d = new MergeDispatcher(policies, heads, history, mock(CommutativeHeadRepository.class), mock(MergeProvenanceRepository.class));
        final MergeDispatcher.LwwOutcome r = d.classify(
                "ENROLLMENT",
                hint("ENROL:enrol-1", "2026-12-25T10:30:00Z"),
                UUID.randomUUID());

        assertThat(r.kind()).isEqualTo(MergeDispatcher.LwwOutcome.Kind.DISCARDED);
        assertThat(r.reason()).contains("not newer");
        verify(heads, never()).upsert(any(), any(), any(), any());
        verify(history, never()).recordDisplacement(any(), any(), any(), any());
    }

    @Test
    void mergeHintParserAcceptsValidPayloadAndRejectsMalformed() {
        final MergeDispatcher.MergeHint valid = MergeDispatcher.MergeHint.parse(Map.of(
                "logicalKey", "EVENT:e-1",
                "clientTimestamp", "2026-12-25T10:00:00Z",
                "prevRevision", 7));
        assertThat(valid).isNotNull();
        assertThat(valid.logicalKey()).isEqualTo("EVENT:e-1");
        assertThat(valid.prevRevision()).isEqualTo(7);

        assertThat(MergeDispatcher.MergeHint.parse(null)).isNull();
        assertThat(MergeDispatcher.MergeHint.parse(Map.of(
                "logicalKey", "EVENT:e-1",
                "clientTimestamp", "not-a-date"))).isNull();
        assertThat(MergeDispatcher.MergeHint.parse(Map.of(
                "clientTimestamp", "2026-12-25T10:00:00Z"))).isNull();
    }
}
