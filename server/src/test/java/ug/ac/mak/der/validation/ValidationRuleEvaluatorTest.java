package ug.ac.mak.der.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import ug.ac.mak.der.metadata.MetadataCatalogRepository;

class ValidationRuleEvaluatorTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private ValidationRuleEvaluator evaluator;

    @BeforeEach
    void setUp() {
        evaluator = new ValidationRuleEvaluator(mock(MetadataCatalogRepository.class));
    }

    @Test
    void detectsLessThanOrEqualViolationAndPassesWhenValid() throws Exception {
        final JsonNode rule = mapper.readTree("""
            {
              "id": "vr000000001",
              "displayName": "Confirmed malaria <= Suspected malaria",
              "instruction": "Confirmed cases cannot exceed suspected cases",
              "importance": "HIGH",
              "operator": "less_than_or_equal_to",
              "leftSide": {
                "expression": "#{deConfirmed}",
                "missingValueStrategy": "SKIP_IF_ANY_VALUE_MISSING"
              },
              "rightSide": {
                "expression": "#{deSuspected}",
                "missingValueStrategy": "SKIP_IF_ANY_VALUE_MISSING"
              }
            }
            """);

        final ValidationRuleEvaluator.EvaluationResult bad =
                evaluator.evaluateRules(List.of(rule), Map.of("deConfirmed", 15.0, "deSuspected", 10.0));
        assertThat(bad.evaluatedCount()).isEqualTo(1);
        assertThat(bad.violations()).hasSize(1);
        assertThat(bad.violations().get(0).ruleUid()).isEqualTo("vr000000001");
        assertThat(bad.violations().get(0).importance()).isEqualTo("HIGH");
        assertThat(bad.deferred()).isEmpty();

        final ValidationRuleEvaluator.EvaluationResult ok =
                evaluator.evaluateRules(List.of(rule), Map.of("deConfirmed", 8.0, "deSuspected", 10.0));
        assertThat(ok.evaluatedCount()).isEqualTo(1);
        assertThat(ok.violations()).isEmpty();
    }

    @Test
    void evaluatesArithmeticAndCategoryOptionComboExpressions() throws Exception {
        final JsonNode rule = mapper.readTree("""
            {
              "id": "vr000000002",
              "displayName": "Male + Female = Total",
              "importance": "MEDIUM",
              "operator": "equal_to",
              "leftSide": {
                "expression": "#{deCases.cocMale} + #{deCases.cocFemale}",
                "missingValueStrategy": "NEVER_SKIP"
              },
              "rightSide": {
                "expression": "#{deTotal}",
                "missingValueStrategy": "NEVER_SKIP"
              }
            }
            """);

        final ValidationRuleEvaluator.EvaluationResult ok = evaluator.evaluateRules(
                List.of(rule),
                Map.of("deCases.cocMale", 4.0, "deCases.cocFemale", 6.0, "deTotal", 10.0));
        assertThat(ok.violations()).isEmpty();
        assertThat(ok.evaluatedCount()).isEqualTo(1);

        final ValidationRuleEvaluator.EvaluationResult bad = evaluator.evaluateRules(
                List.of(rule),
                Map.of("deCases.cocMale", 4.0, "deCases.cocFemale", 7.0, "deTotal", 10.0));
        assertThat(bad.violations()).hasSize(1);
    }

    @Test
    void evaluatesCompulsoryAndExclusivePairs() throws Exception {
        final JsonNode compulsory = mapper.readTree("""
            {
              "id": "vr000000003",
              "displayName": "Tested requires Positive count",
              "importance": "HIGH",
              "operator": "compulsory_pair",
              "leftSide": { "expression": "#{deTested}" },
              "rightSide": { "expression": "#{dePositive}" }
            }
            """);

        final ValidationRuleEvaluator.EvaluationResult failed = evaluator.evaluateRules(
                List.of(compulsory), Map.of("deTested", 20.0));
        assertThat(failed.violations()).hasSize(1);

        final ValidationRuleEvaluator.EvaluationResult passed = evaluator.evaluateRules(
                List.of(compulsory), Map.of("deTested", 20.0, "dePositive", 3.0));
        assertThat(passed.violations()).isEmpty();
    }

    @Test
    void recordsUnsupportedCentralTokensInDeferredLedger() throws Exception {
        final JsonNode unsupported = mapper.readTree("""
            {
              "id": "vr000000004",
              "displayName": "Population indicator check",
              "importance": "MEDIUM",
              "operator": "less_than_or_equal_to",
              "leftSide": { "expression": "#{deVisits}" },
              "rightSide": { "expression": "I{indCatchmentPop}" }
            }
            """);

        final ValidationRuleEvaluator.EvaluationResult res = evaluator.evaluateRules(
                List.of(unsupported), Map.of("deVisits", 12.0));
        assertThat(res.evaluatedCount()).isZero();
        assertThat(res.violations()).isEmpty();
        assertThat(res.deferred()).hasSize(1);
        assertThat(res.deferred().get(0).ruleUid()).isEqualTo("vr000000004");
        assertThat(res.deferred().get(0).reason()).contains("central-only");
    }

    /* ──────────────────────────────────────────────────────────────
     * Gap-#9 — statistical / null-handling functions are now
     * evaluated locally. Rules that previously landed in the
     * deferred ledger (because they named greatest / avg / isNull /
     * log / etc.) now produce violations or pass as DHIS2 central
     * would. Remaining deferred: indicators I{}, program indicators
     * A{}, org-unit groups OUG{}, reporting rates R{}.
     * ────────────────────────────────────────────────────────────── */

    /** Rule shape: {@code left <= rhs}. A violation fires when the
     *  resolved {@code leftExpr} is strictly greater than {@code rhs}
     *  — i.e. the DHIS2 invariant "left must be ≤ right" is broken.
     *  Makes it easy to assert "the function returned N" by picking
     *  an rhs just below N. */
    private JsonNode gt(final String leftExpr, final double rhs) throws Exception {
        return mapper.readTree("""
            {
              "id": "vr0000gap09",
              "displayName": "fn test",
              "importance": "LOW",
              "operator": "less_than_or_equal_to",
              "leftSide":  { "expression": "%s" },
              "rightSide": { "expression": "%s" }
            }
            """.formatted(leftExpr, Double.toString(rhs)));
    }

    @Test
    void gap9_greatestPicksMaxOfRefs() throws Exception {
        final ValidationRuleEvaluator.EvaluationResult r = evaluator.evaluateRules(
                List.of(gt("greatest(#{deA}, #{deB}, #{deC})", 5.0)),
                Map.of("deA", 2.0, "deB", 7.0, "deC", 3.0));
        assertThat(r.evaluatedCount()).isEqualTo(1);
        assertThat(r.violations()).hasSize(1); // 7 > 5
        assertThat(r.deferred()).isEmpty();
    }

    @Test
    void gap9_avgAcrossThreeDataElements() throws Exception {
        /* avg(10, 20, 30) = 20 ; 20 > 15 → violation. */
        final ValidationRuleEvaluator.EvaluationResult r = evaluator.evaluateRules(
                List.of(gt("avg(#{deA}, #{deB}, #{deC})", 15.0)),
                Map.of("deA", 10.0, "deB", 20.0, "deC", 30.0));
        assertThat(r.violations()).hasSize(1);
        assertThat(r.deferred()).isEmpty();
    }

    @Test
    void gap9_isNullDistinguishesMissingFromZero() throws Exception {
        /* isNull(#{deMissing}) == 1 — the extra #{deOther}*0 term
         * keeps the rule from being pre-filtered as "unrelated to the
         * supplied values" since the engine skips rules whose refs
         * don't intersect the inputs at all. Arithmetic value stays
         * 1 (1 + 1*0). 1 ≤ 0 is false → violation. */
        final ValidationRuleEvaluator.EvaluationResult missing = evaluator.evaluateRules(
                List.of(gt("isNull(#{deMissing}) + #{deOther} * 0", 0.0)),
                Map.of("deOther", 1.0));
        assertThat(missing.violations()).hasSize(1);
        /* With the ref present (even at zero) isNull is 0 → no violation. */
        final ValidationRuleEvaluator.EvaluationResult present = evaluator.evaluateRules(
                List.of(gt("isNull(#{deMissing}) + #{deOther} * 0", 0.0)),
                Map.of("deMissing", 0.0, "deOther", 1.0));
        assertThat(present.violations()).isEmpty();
    }

    @Test
    void gap9_firstNonNullReturnsFirstPresent() throws Exception {
        /* firstNonNull(#{missing}, #{deB}) == 42 ; 42 > 10 → violation. */
        final ValidationRuleEvaluator.EvaluationResult r = evaluator.evaluateRules(
                List.of(gt("firstNonNull(#{missing}, #{deB}, #{deC})", 10.0)),
                Map.of("deB", 42.0, "deC", 99.0));
        assertThat(r.violations()).hasSize(1);
    }

    @Test
    void gap9_leastAndLogAndNestedFns() throws Exception {
        /* log(100) ≈ 4.605 ; least(4.6, 5.0) == 4.6 ; 4.6 > 4.0 → violation. */
        final ValidationRuleEvaluator.EvaluationResult r = evaluator.evaluateRules(
                List.of(gt("least(log(#{deA}), 5.0)", 4.0)),
                Map.of("deA", 100.0));
        assertThat(r.evaluatedCount()).isEqualTo(1);
        assertThat(r.violations()).hasSize(1);
    }

    @Test
    void gap9_medianAndStdDev() throws Exception {
        /* median(1, 2, 3, 4, 5) == 3 ; 3 > 2 → violation. */
        assertThat(evaluator.evaluateRules(
                List.of(gt("median(#{a}, #{b}, #{c}, #{d}, #{e})", 2.0)),
                Map.of("a", 1.0, "b", 2.0, "c", 3.0, "d", 4.0, "e", 5.0))
                .violations()).hasSize(1);
        /* stdDev(1, 1, 1, 1) == 0 ; 0 > -1 → violation. */
        assertThat(evaluator.evaluateRules(
                List.of(gt("stdDev(#{a}, #{b}, #{c}, #{d})", -1.0)),
                Map.of("a", 1.0, "b", 1.0, "c", 1.0, "d", 1.0))
                .violations()).hasSize(1);
    }

    @Test
    void gap9_ifPicksThenBranch() throws Exception {
        /* if(#{cond}, #{t}, #{f}) with cond=1 → t=100 ; 100 > 50 → violation. */
        final ValidationRuleEvaluator.EvaluationResult r = evaluator.evaluateRules(
                List.of(gt("if(#{cond}, #{t}, #{f})", 50.0)),
                Map.of("cond", 1.0, "t", 100.0, "f", 10.0));
        assertThat(r.violations()).hasSize(1);
    }

    @Test
    void gap9_indicatorsStillDeferred() throws Exception {
        /* I{...} / A{...} / OUG{...} / R{...} remain deferred — they
         * need metadata / dataset roll-up logic outside this slice. */
        final JsonNode indicatorRule = mapper.readTree("""
            {
              "id": "vrInd0001",
              "displayName": "Indicator check",
              "importance": "MEDIUM",
              "operator": "less_than_or_equal_to",
              "leftSide":  { "expression": "#{deX}" },
              "rightSide": { "expression": "I{someIndicator}" }
            }
            """);
        final ValidationRuleEvaluator.EvaluationResult r = evaluator.evaluateRules(
                List.of(indicatorRule), Map.of("deX", 1.0));
        assertThat(r.deferred()).hasSize(1);
        assertThat(r.deferred().get(0).reason()).contains("central-only");
    }
}
