package ug.ac.mak.der.integration.dhis2.emulator;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ug.ac.mak.der.validation.ValidationRuleEvaluator;
import ug.ac.mak.der.security.EdgeUserPrincipal;
import ug.ac.mak.der.workflows.aggregate.AggregateDataValue;
import ug.ac.mak.der.workflows.aggregate.AggregateDataValueRepository;

/**
 * Proposal §2.8 & §3.4 — Standard DHIS2 {@code GET /api/validation/dataSet/{uid}}
 * endpoint backed by DER's local {@link ValidationRuleEvaluator}.
 *
 * <p>Returns DHIS2-shaped {@code validationRuleViolations} alongside explicit
 * {@code deferredRules} so operators and reference-comparison harnesses can
 * measure exact agreement with Central DHIS2.</p>
 */
@RestController
@RequestMapping(path = "/api/validation", produces = MediaType.APPLICATION_JSON_VALUE)
public class ValidationApiController {

    private final AggregateDataValueRepository values;
    private final ValidationRuleEvaluator evaluator;

    public ValidationApiController(final AggregateDataValueRepository values,
                                   final ValidationRuleEvaluator evaluator) {
        this.values = Objects.requireNonNull(values, "values");
        this.evaluator = Objects.requireNonNull(evaluator, "evaluator");
    }

    @GetMapping("/dataSet/{uid}")
    public ResponseEntity<Map<String, Object>> validateDataSet(
            final Authentication auth,
            @PathVariable("uid") final String dataSetUid,
            @RequestParam(name = "pe", required = false) final String period,
            @RequestParam(name = "ou", required = false) final String orgUnit) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final List<AggregateDataValue> rows = values.findByFilter(orgUnit, period, 1000);
        final Map<String, Double> numeric = new LinkedHashMap<>();
        for (final AggregateDataValue r : rows) {
            if (r.valueText() == null || r.valueText().isBlank()) {
                continue;
            }
            try {
                final double d = Double.parseDouble(r.valueText().trim());
                numeric.put(r.dataElementUid() + "." + r.categoryOptionComboUid(), d);
                numeric.merge(r.dataElementUid(), d, Double::sum);
            } catch (NumberFormatException ignored) {
                // Non-numeric cell skipped by DHIS2 arithmetic validation rules.
            }
        }
        final ValidationRuleEvaluator.EvaluationResult eval = evaluator.evaluateMirrored(numeric);
        final List<Map<String, Object>> violations = eval.violations().stream()
                .map(v -> {
                    final Map<String, Object> m = new LinkedHashMap<>();
                    m.put("validationRule", Map.of("id", v.ruleUid(), "displayName", v.displayName()));
                    m.put("importance", v.importance());
                    m.put("operator", v.operator());
                    m.put("leftsideValue", v.leftValue());
                    m.put("rightsideValue", v.rightValue());
                    m.put("message", v.message());
                    return m;
                })
                .toList();
        final List<Map<String, Object>> deferred = eval.deferred().stream()
                .map(d -> {
                    final Map<String, Object> m = new LinkedHashMap<>();
                    m.put("ruleUid", d.ruleUid());
                    m.put("displayName", d.displayName());
                    m.put("reason", d.reason());
                    return m;
                })
                .toList();

        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("dataSet", dataSetUid);
        body.put("period", period);
        body.put("orgUnit", orgUnit);
        body.put("evaluatedCount", eval.evaluatedCount());
        body.put("validationRuleViolations", violations);
        body.put("deferredRules", deferred);
        return ResponseEntity.ok(body);
    }
}
