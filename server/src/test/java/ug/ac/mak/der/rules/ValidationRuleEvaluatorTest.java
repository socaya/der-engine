package ug.ac.mak.der.rules;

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
}
