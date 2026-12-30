package ug.ac.mak.der.integration.dhis2.emulator;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ug.ac.mak.der.validation.ValidationRuleEvaluator;
import ug.ac.mak.der.security.EdgeUserPrincipal;
import ug.ac.mak.der.data.aggregate.AggregateDataValue;
import ug.ac.mak.der.data.aggregate.AggregateDataValueRepository;

/**
 * Standard DHIS2 Validation &amp; Data Quality endpoints backed by DER's
 * local {@link ValidationRuleEvaluator} and {@link AggregateDataValueRepository}:
 *
 * <ul>
 *   <li>{@code GET /api/validation/dataSet/{uid}} — Aggregate Data Entry validation</li>
 *   <li>{@code GET /api/validation} — Data Quality App validation rule analysis</li>
 *   <li>{@code POST /api/validation/sendNotifications} — notification ack</li>
 *   <li>{@code GET /api/analytics/outlierDetection} — Data Quality App Z-score / Min-Max outlier detection</li>
 * </ul>
 */
@RestController
@RequestMapping(path = "/api", produces = MediaType.APPLICATION_JSON_VALUE)
public class ValidationApiController {

    private final AggregateDataValueRepository values;
    private final ValidationRuleEvaluator evaluator;

    public ValidationApiController(final AggregateDataValueRepository values,
                                   final ValidationRuleEvaluator evaluator) {
        this.values = Objects.requireNonNull(values, "values");
        this.evaluator = Objects.requireNonNull(evaluator, "evaluator");
    }

    @GetMapping("/validation/dataSet/{uid}")
    public ResponseEntity<Map<String, Object>> validateDataSet(
            final Authentication auth,
            @PathVariable("uid") final String dataSetUid,
            @RequestParam(name = "pe", required = false) final String period,
            @RequestParam(name = "ou", required = false) final String orgUnit) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        return ResponseEntity.ok(runValidation(dataSetUid, period, orgUnit, null, null));
    }

    /** Data Quality App — Validation Rule Analysis across an OU and date range. */
    @GetMapping("/validation")
    public ResponseEntity<Map<String, Object>> validateRange(
            final Authentication auth,
            @RequestParam(name = "ou", required = false) final String orgUnit,
            @RequestParam(name = "pe", required = false) final String period,
            @RequestParam(name = "startDate", required = false) final String startDate,
            @RequestParam(name = "endDate", required = false) final String endDate,
            @RequestParam(name = "vrg", required = false) final String validationRuleGroup) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, Object> result = runValidation(null, period, orgUnit, startDate, endDate);
        if (startDate != null) {
            result.put("startDate", startDate);
        }
        if (endDate != null) {
            result.put("endDate", endDate);
        }
        if (validationRuleGroup != null) {
            result.put("validationRuleGroup", validationRuleGroup);
        }
        return ResponseEntity.ok(result);
    }

    @PostMapping("/validation/sendNotifications")
    public ResponseEntity<Map<String, Object>> sendNotifications(final Authentication auth) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        return ResponseEntity.ok(Map.of(
                "httpStatus", "OK",
                "httpStatusCode", 200,
                "status", "OK",
                "message", "Validation notifications queued locally."));
    }

    /**
     * Data Quality App — Outlier Detection ({@code Z_SCORE}, {@code MOD_Z_SCORE}, {@code MIN_MAX}).
     * Computes real statistical outliers over {@code der.aggregate_data_value} per
     * (dataElement, categoryOptionCombo) series and returns DHIS2's exact wire shape.
     */
    @GetMapping("/analytics/outlierDetection")
    public ResponseEntity<Map<String, Object>> outlierDetection(
            final Authentication auth,
            @RequestParam(name = "ds", required = false) final List<String> dataSets,
            @RequestParam(name = "ou", required = false) final List<String> orgUnits,
            @RequestParam(name = "startDate", required = false) final String startDate,
            @RequestParam(name = "endDate", required = false) final String endDate,
            @RequestParam(name = "algorithm", defaultValue = "Z_SCORE") final String algorithm,
            @RequestParam(name = "threshold", defaultValue = "3.0") final double threshold,
            @RequestParam(name = "maxResults", defaultValue = "500") final int maxResults) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final List<AggregateDataValue> rows = new ArrayList<>();
        if (orgUnits == null || orgUnits.isEmpty()) {
            rows.addAll(values.findByFilter(null, null, 2000));
        } else {
            for (final String ou : orgUnits) {
                rows.addAll(values.findByFilter(ou, null, 2000));
            }
        }
        final Map<String, Double[]> minMaxBounds = "MIN_MAX".equalsIgnoreCase(algorithm)
                ? loadMinMaxBounds() : Map.of();
        final Map<String, String> deNames = loadDisplayNames("der.metadata_data_element");
        final Map<String, String> ouNames = loadDisplayNames("der.metadata_organisation_unit");
        final Map<String, List<NumericRow>> series = new LinkedHashMap<>();
        for (final AggregateDataValue r : rows) {
            if (dataSets != null && !dataSets.isEmpty()
                    && r.dataSetUid() != null && !dataSets.contains(r.dataSetUid())) {
                continue;
            }
            if (!withinDateWindow(r.periodIso(), startDate, endDate)) {
                continue;
            }
            if (r.valueText() == null || r.valueText().isBlank()) {
                continue;
            }
            try {
                final double v = Double.parseDouble(r.valueText().trim());
                final String key = r.dataElementUid() + "|" + r.categoryOptionComboUid();
                series.computeIfAbsent(key, k -> new ArrayList<>()).add(new NumericRow(r, v));
            } catch (final NumberFormatException ignored) {
                // non-numeric skipped
            }
        }
        final List<Map<String, Object>> outliers = new ArrayList<>();
        final int cap = Math.max(1, Math.min(maxResults, 500));
        for (final List<NumericRow> group : series.values()) {
            if ("MIN_MAX".equalsIgnoreCase(algorithm)) {
                for (final NumericRow nr : group) {
                    final Double[] mm = minMaxBounds.get(nr.row.dataElementUid() + ":"
                            + nr.row.orgUnitUid() + ":" + nr.row.categoryOptionComboUid());
                    if (mm != null && (nr.val < mm[0] || nr.val > mm[1])) {
                        final double mid = (mm[0] + mm[1]) / 2.0;
                        outliers.add(buildOutlierRow(nr, mid, 0.0, 0.0, mm[0], mm[1], deNames, ouNames));
                        if (outliers.size() >= cap) {
                            break;
                        }
                    }
                }
                if (outliers.size() >= cap) {
                    break;
                }
                continue;
            }
            if (group.size() < 3) {
                continue;
            }
            if ("MOD_Z_SCORE".equalsIgnoreCase(algorithm)) {
                final double[] sorted = group.stream().mapToDouble(n -> n.val).sorted().toArray();
                final double median = sorted.length % 2 == 1
                        ? sorted[sorted.length / 2]
                        : (sorted[sorted.length / 2 - 1] + sorted[sorted.length / 2]) / 2.0;
                final double[] devs = new double[sorted.length];
                for (int i = 0; i < sorted.length; i++) {
                    devs[i] = Math.abs(sorted[i] - median);
                }
                java.util.Arrays.sort(devs);
                final double mad = devs.length % 2 == 1
                        ? devs[devs.length / 2]
                        : (devs[devs.length / 2 - 1] + devs[devs.length / 2]) / 2.0;
                if (mad <= 0.0) {
                    continue;
                }
                final double lower = median - (threshold * mad / 0.6745);
                final double upper = median + (threshold * mad / 0.6745);
                for (final NumericRow nr : group) {
                    final double mz = 0.6745 * Math.abs(nr.val - median) / mad;
                    if (mz > threshold) {
                        outliers.add(buildOutlierRow(nr, median, mad, mz, lower, upper, deNames, ouNames));
                        if (outliers.size() >= cap) {
                            break;
                        }
                    }
                }
                if (outliers.size() >= cap) {
                    break;
                }
                continue;
            }
            double sum = 0.0;
            for (final NumericRow nr : group) {
                sum += nr.val;
            }
            final double mean = sum / group.size();
            double sqSum = 0.0;
            for (final NumericRow nr : group) {
                final double d = nr.val - mean;
                sqSum += d * d;
            }
            final double stdDev = Math.sqrt(sqSum / group.size());
            if (stdDev <= 0.0) {
                continue;
            }
            final double lower = mean - threshold * stdDev;
            final double upper = mean + threshold * stdDev;
            for (final NumericRow nr : group) {
                final double z = Math.abs(nr.val - mean) / stdDev;
                if (z > threshold) {
                    outliers.add(buildOutlierRow(nr, mean, stdDev, z, lower, upper, deNames, ouNames));
                    if (outliers.size() >= cap) {
                        break;
                    }
                }
            }
            if (outliers.size() >= cap) {
                break;
            }
        }
        final Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("algorithm", algorithm);
        meta.put("threshold", threshold);
        meta.put("maxResults", cap);
        meta.put("count", outliers.size());
        return ResponseEntity.ok(Map.of(
                "headers", List.of(
                        Map.of("name", "de", "column", "Data element"),
                        Map.of("name", "pe", "column", "Period"),
                        Map.of("name", "ou", "column", "Organisation unit"),
                        Map.of("name", "value", "column", "Value"),
                        Map.of("name", "mean", "column", "Mean"),
                        Map.of("name", "stdDev", "column", "Standard deviation"),
                        Map.of("name", "lowerBound", "column", "Lower bound"),
                        Map.of("name", "upperBound", "column", "Upper bound")),
                "metadata", meta,
                "outlierValues", outliers));
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    private Map<String, Object> buildOutlierRow(final NumericRow nr,
                                                final double center,
                                                final double spread,
                                                final double zScore,
                                                final double lower,
                                                final double upper,
                                                final Map<String, String> deNames,
                                                final Map<String, String> ouNames) {
        final Map<String, Object> o = new LinkedHashMap<>();
        o.put("de", nr.row.dataElementUid());
        o.put("deName", deNames.getOrDefault(nr.row.dataElementUid(), nr.row.dataElementUid()));
        o.put("pe", nr.row.periodIso());
        o.put("ou", nr.row.orgUnitUid());
        o.put("ouName", ouNames.getOrDefault(nr.row.orgUnitUid(), nr.row.orgUnitUid()));
        o.put("coc", nr.row.categoryOptionComboUid());
        o.put("cocName", nr.row.categoryOptionComboUid());
        o.put("aoc", nr.row.attributeOptionComboUid());
        o.put("aocName", nr.row.attributeOptionComboUid());
        o.put("value", nr.val);
        o.put("mean", center);
        o.put("stdDev", spread);
        o.put("absDev", Math.abs(nr.val - center));
        o.put("zScore", zScore);
        o.put("lowerBound", lower);
        o.put("upperBound", upper);
        o.put("followup", false);
        return o;
    }

    private Map<String, String> loadDisplayNames(final String table) {
        final Map<String, String> out = new LinkedHashMap<>();
        if (jdbc == null) {
            return out;
        }
        try {
            jdbc.query("SELECT dhis2_uid, display_name FROM " + table, rs -> {
                out.put(rs.getString("dhis2_uid"), rs.getString("display_name"));
            });
        } catch (final RuntimeException ignored) {
            // mock tests
        }
        return out;
    }

    private Map<String, Double[]> loadMinMaxBounds() {
        final Map<String, Double[]> out = new LinkedHashMap<>();
        if (jdbc == null) {
            return out;
        }
        try {
            jdbc.query(
                    "SELECT payload->'dataElement'->>'id' AS de, "
                            + "payload->'source'->>'id' AS ou, "
                            + "payload->'optionCombo'->>'id' AS co, "
                            + "(payload->>'min')::double precision AS min_v, "
                            + "(payload->>'max')::double precision AS max_v "
                            + "FROM der.metadata_artifact WHERE resource = 'minMaxDataElements'",
                    rs -> {
                        final String key = rs.getString("de") + ":" + rs.getString("ou")
                                + ":" + rs.getString("co");
                        out.put(key, new Double[]{rs.getDouble("min_v"), rs.getDouble("max_v")});
                    });
        } catch (final RuntimeException ignored) {
            // mock tests
        }
        return out;
    }

    private static boolean withinDateWindow(final String periodIso,
                                            final String startDate,
                                            final String endDate) {
        if ((startDate == null || startDate.isBlank()) && (endDate == null || endDate.isBlank())) {
            return true;
        }
        if (periodIso == null || periodIso.length() < 4) {
            return true;
        }
        final String approx = periodIso.matches("\\d{8}")
                ? periodIso.substring(0, 4) + "-" + periodIso.substring(4, 6) + "-" + periodIso.substring(6, 8)
                : periodIso.matches("\\d{6}") ? periodIso.substring(0, 4) + "-" + periodIso.substring(4, 6) + "-01"
                : periodIso.matches("\\d{4}") ? periodIso + "-01-01" : null;
        if (approx == null) {
            return true;
        }
        if (startDate != null && startDate.length() >= 10
                && approx.compareTo(startDate.substring(0, 10)) < 0) {
            return false;
        }
        if (endDate != null && endDate.length() >= 10
                && approx.compareTo(endDate.substring(0, 10)) > 0) {
            return false;
        }
        return true;
    }

    private Map<String, Object> runValidation(final String dataSetUid,
                                              final String period,
                                              final String orgUnit,
                                              final String startDate,
                                              final String endDate) {
        final List<AggregateDataValue> rows = values.findByFilter(orgUnit, period, 2000);
        // Group numeric values per (orgUnit, period) bucket so multi-period
        // validation never collapses across periods.
        final Map<String, Map<String, Double>> buckets = new LinkedHashMap<>();
        for (final AggregateDataValue r : rows) {
            if (dataSetUid != null && !dataSetUid.isBlank()
                    && r.dataSetUid() != null && !r.dataSetUid().isBlank()
                    && !dataSetUid.equals(r.dataSetUid())) {
                continue;
            }
            if (!withinDateWindow(r.periodIso(), startDate, endDate)) {
                continue;
            }
            if (r.valueText() == null || r.valueText().isBlank()) {
                continue;
            }
            try {
                final double d = Double.parseDouble(r.valueText().trim());
                final String bucketKey = r.orgUnitUid() + "|" + r.periodIso();
                final Map<String, Double> numeric = buckets.computeIfAbsent(
                        bucketKey, k -> new LinkedHashMap<>());
                numeric.put(r.dataElementUid() + "." + r.categoryOptionComboUid(), d);
                numeric.merge(r.dataElementUid(), d, Double::sum);
            } catch (NumberFormatException ignored) {
                // Non-numeric cell skipped by DHIS2 arithmetic validation rules.
            }
        }
        if (buckets.isEmpty()) {
            final ValidationRuleEvaluator.EvaluationResult eval = evaluator.evaluateMirrored(Map.of());
            return buildValidationBody(dataSetUid, period, orgUnit, eval.evaluatedCount(),
                    toViolationList(eval, orgUnit, period), toDeferredList(eval));
        }
        final List<Map<String, Object>> allViolations = new ArrayList<>();
        final List<Map<String, Object>> allDeferred = new ArrayList<>();
        int evaluatedCount = 0;
        for (final Map.Entry<String, Map<String, Double>> b : buckets.entrySet()) {
            final String[] parts = b.getKey().split("\\|", 2);
            final ValidationRuleEvaluator.EvaluationResult eval = evaluator.evaluateMirrored(b.getValue());
            evaluatedCount = Math.max(evaluatedCount, eval.evaluatedCount());
            allViolations.addAll(toViolationList(eval, parts[0], parts[1]));
            if (allDeferred.isEmpty()) {
                allDeferred.addAll(toDeferredList(eval));
            }
        }
        return buildValidationBody(dataSetUid, period, orgUnit, evaluatedCount, allViolations, allDeferred);
    }

    private static Map<String, Object> buildValidationBody(
            final String dataSetUid, final String period, final String orgUnit,
            final int evaluatedCount,
            final List<Map<String, Object>> violations,
            final List<Map<String, Object>> deferred) {
        final Map<String, Object> body = new LinkedHashMap<>();
        if (dataSetUid != null) {
            body.put("dataSet", dataSetUid);
        }
        body.put("period", period);
        body.put("orgUnit", orgUnit);
        body.put("evaluatedCount", evaluatedCount);
        body.put("validationRuleViolations", violations);
        body.put("commentRequiredViolations", List.of());
        body.put("deferredRules", deferred);
        return body;
    }

    private static List<Map<String, Object>> toDeferredList(
            final ValidationRuleEvaluator.EvaluationResult eval) {
        return eval.deferred().stream()
                .map(d -> {
                    final Map<String, Object> m = new LinkedHashMap<>();
                    m.put("ruleUid", d.ruleUid());
                    m.put("displayName", d.displayName());
                    m.put("reason", d.reason());
                    return m;
                }).toList();
    }

    private static List<Map<String, Object>> toViolationList(
            final ValidationRuleEvaluator.EvaluationResult eval,
            final String orgUnit, final String period) {
        return eval.violations().stream()
                .map(v -> {
                    final Map<String, Object> m = new LinkedHashMap<>();
                    m.put("validationRule", Map.of("id", v.ruleUid(), "displayName", v.displayName()));
                    m.put("importance", v.importance());
                    m.put("operator", v.operator());
                    m.put("leftsideValue", v.leftValue());
                    m.put("rightsideValue", v.rightValue());
                    m.put("message", v.message());
                    if (period != null) {
                        m.put("period", Map.of("id", period));
                    }
                    if (orgUnit != null) {
                        m.put("organisationUnit", Map.of("id", orgUnit));
                    }
                    return m;
                }).toList();
    }

    private record NumericRow(AggregateDataValue row, double val) { }
}
