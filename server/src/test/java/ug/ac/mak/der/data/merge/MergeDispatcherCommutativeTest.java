package ug.ac.mak.der.data.merge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/** ADR-0042 Phase C -- verifies COMMUTATIVE dispatch. */
class MergeDispatcherCommutativeTest {

    private static final String LK = "AGG:ds1:ouFac1:202612:dePatients:cocDefault";
    private static final String ET = "AGGREGATE_DATA_VALUE";

    private MergeDispatcher newDispatcher(
            final MergePolicyRepository policies,
            final CommutativeHeadRepository commutative,
            final MergeProvenanceRepository provenance) {
        return new MergeDispatcher(
                policies,
                mock(LogicalHeadRepository.class),
                mock(HistoricDivergenceRepository.class),
                commutative,
                provenance);
    }

    private MergeDispatcher.MergeHint hint(final BigDecimal value) {
        return new MergeDispatcher.MergeHint(LK, Instant.parse("2026-12-25T10:00:00Z"), null, value);
    }

    @Test
    void insertAndSummedOnFirstContribution() {
        final MergePolicyRepository policies = mock(MergePolicyRepository.class);
        final CommutativeHeadRepository commutative = mock(CommutativeHeadRepository.class);
        final MergeProvenanceRepository provenance = mock(MergeProvenanceRepository.class);
        when(policies.classFor(ET)).thenReturn(MergePolicyClass.COMMUTATIVE);
        when(commutative.fold(eq(LK), eq(ET), any(), any()))
                .thenReturn(new CommutativeHeadRepository.FoldResult(new BigDecimal("14"), 1));

        final MergeDispatcher d = newDispatcher(policies, commutative, provenance);
        final UUID opId = UUID.randomUUID();
        final MergeDispatcher.LwwOutcome r = d.classify(ET, hint(new BigDecimal("14")), opId);

        assertThat(r.kind()).isEqualTo(MergeDispatcher.LwwOutcome.Kind.INSERT_AND_SUMMED);
        assertThat(r.runningSum()).isEqualByComparingTo("14");
        assertThat(r.contributorCount()).isEqualTo(1);
        verify(provenance).record(eq(opId), eq(opId), any(), any());
    }

    @Test
    void insertAndSummedOnSecondContributionAddsToRunningTotal() {
        final MergePolicyRepository policies = mock(MergePolicyRepository.class);
        final CommutativeHeadRepository commutative = mock(CommutativeHeadRepository.class);
        final MergeProvenanceRepository provenance = mock(MergeProvenanceRepository.class);
        when(policies.classFor(ET)).thenReturn(MergePolicyClass.COMMUTATIVE);
        // First call: head already has 14 from a prior contributor; adding 7 -> 21, count=2.
        when(commutative.fold(eq(LK), eq(ET), any(), any()))
                .thenReturn(new CommutativeHeadRepository.FoldResult(new BigDecimal("21"), 2));

        final MergeDispatcher d = newDispatcher(policies, commutative, provenance);
        final UUID opId = UUID.randomUUID();
        final MergeDispatcher.LwwOutcome r = d.classify(ET, hint(new BigDecimal("7")), opId);

        assertThat(r.runningSum()).isEqualByComparingTo("21");
        assertThat(r.contributorCount()).isEqualTo(2);
    }

    @Test
    void manualFallbackWhenHintLacksNumericValue() {
        final MergePolicyRepository policies = mock(MergePolicyRepository.class);
        final CommutativeHeadRepository commutative = mock(CommutativeHeadRepository.class);
        final MergeProvenanceRepository provenance = mock(MergeProvenanceRepository.class);
        when(policies.classFor(ET)).thenReturn(MergePolicyClass.COMMUTATIVE);

        final MergeDispatcher d = newDispatcher(policies, commutative, provenance);
        final MergeDispatcher.LwwOutcome r = d.classify(
                ET,
                new MergeDispatcher.MergeHint(LK, Instant.parse("2026-12-25T10:00:00Z"), null, null),
                UUID.randomUUID());

        assertThat(r.kind()).isEqualTo(MergeDispatcher.LwwOutcome.Kind.MANUAL_FALLBACK);
        verify(commutative, never()).fold(any(), any(), any(), any());
        verify(provenance, never()).record(any(), any(), any(), any());
    }

    @Test
    void manualFallbackWhenHintAbsentEntirely() {
        final MergePolicyRepository policies = mock(MergePolicyRepository.class);
        when(policies.classFor(ET)).thenReturn(MergePolicyClass.COMMUTATIVE);
        final MergeDispatcher d = newDispatcher(policies,
                mock(CommutativeHeadRepository.class),
                mock(MergeProvenanceRepository.class));

        assertThat(d.classify(ET, null, UUID.randomUUID()).kind())
                .isEqualTo(MergeDispatcher.LwwOutcome.Kind.MANUAL_FALLBACK);
    }

    @Test
    void mergeHintParserAcceptsNumericValueFromNumberOrString() {
        final MergeDispatcher.MergeHint fromNumber = MergeDispatcher.MergeHint.parse(Map.of(
                "logicalKey", LK,
                "clientTimestamp", "2026-12-25T10:00:00Z",
                "numericValue", 42));
        assertThat(fromNumber).isNotNull();
        assertThat(fromNumber.numericValue()).isEqualByComparingTo("42");

        final MergeDispatcher.MergeHint fromString = MergeDispatcher.MergeHint.parse(Map.of(
                "logicalKey", LK,
                "clientTimestamp", "2026-12-25T10:00:00Z",
                "numericValue", "3.14"));
        assertThat(fromString).isNotNull();
        assertThat(fromString.numericValue()).isEqualByComparingTo("3.14");

        // Timestamp absent is OK for COMMUTATIVE as long as numericValue is present.
        final MergeDispatcher.MergeHint tsAbsent = MergeDispatcher.MergeHint.parse(Map.of(
                "logicalKey", LK,
                "numericValue", 1));
        assertThat(tsAbsent).isNotNull();
        assertThat(tsAbsent.numericValue()).isEqualByComparingTo("1");
        assertThat(tsAbsent.clientTimestamp()).isNull();
    }
}
