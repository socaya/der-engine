package ug.ac.mak.der.rules;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import ug.ac.mak.der.metadata.MetadataCatalogRepository;

/**
 * Offline DHIS2 aggregate {@code validationRules} evaluator + deferred-rule ledger.
 *
 * <p>Evaluates a defined, supported subset of DHIS2 validation rules locally
 * against mirrored {@code validationRules} metadata
 * ({@code der.metadata_catalog_item}):</p>
 * <ul>
 *   <li>Operands: {@code #{dataElementUid}} and
 *       {@code #{dataElementUid.categoryOptionComboUid}}</li>
 *   <li>Arithmetic: {@code +}, {@code -}, {@code *}, {@code /}, unary minus,
 *       parentheses, numeric constants</li>
 *   <li>Operators: {@code equal_to}, {@code not_equal_to},
 *       {@code greater_than}, {@code greater_than_or_equal_to},
 *       {@code less_than}, {@code less_than_or_equal_to},
 *       {@code compulsory_pair}, {@code exclusive_pair}</li>
 *   <li>Missing value strategies: {@code SKIP_IF_ANY_VALUE_MISSING},
 *       {@code SKIP_IF_ALL_VALUES_MISSING}, {@code NEVER_SKIP}</li>
 * </ul>
 *
 * <p>Rules using unsupported DHIS2 syntax (indicators {@code I{...}},
 * program indicators {@code A{...}}, org-unit groups {@code OUG{...}},
 * reporting rates {@code R{...}}, statistical functions, or unknown
 * operators) are recorded explicitly in {@link EvaluationResult#deferred()}
 * so operators and evaluation harnesses can track local vs. deferred checks.</p>
 */
@Service
public class ValidationRuleEvaluator {

    private static final Logger LOG = LoggerFactory.getLogger(ValidationRuleEvaluator.class);

    private static final Pattern DE_REF = Pattern.compile("#\\{([A-Za-z0-9_]+)(?:\\.([A-Za-z0-9_]+))?\\}");
    private static final Pattern UNSUPPORTED_REF = Pattern.compile("\\b(?:[AIRDC]|OUG)\\{[^}]+\\}|\\b(?:if|isNull|isNotNull|firstNonNull|greatest|least|log|log10|avg|stdDev|median|percentileCont)\\s*\\(");
    private static final double EPSILON = 1e-9;

    private final MetadataCatalogRepository catalog;

    public ValidationRuleEvaluator(final MetadataCatalogRepository catalog) {
        this.catalog = Objects.requireNonNull(catalog, "catalog");
    }

    public record Violation(
            String ruleUid,
            String displayName,
            String importance,
            String operator,
            Double leftValue,
            Double rightValue,
            String message,
            String primaryDataElementUid) { }

    public record DeferredRule(
            String ruleUid,
            String displayName,
            String reason) { }

    public record EvaluationResult(
            int evaluatedCount,
            List<Violation> violations,
            List<DeferredRule> deferred) { }

    /** Evaluate all mirrored {@code validationRules} against the given
     *  aggregate values map. Keys may be {@code "deUid"} or
     *  {@code "deUid.cocUid"}. */
    public EvaluationResult evaluateMirrored(final Map<String, Double> values) {
        final List<MetadataCatalogRepository.CatalogItem> items =
                catalog.findByResource("validationRules");
        final List<JsonNode> ruleNodes = items.stream()
                .map(MetadataCatalogRepository.CatalogItem::payload)
                .toList();
        return evaluateRules(ruleNodes, values);
    }

    /** Pure evaluation entrypoint — also used directly by unit tests and
     *  reference-comparison harnesses without requiring a database. */
    public EvaluationResult evaluateRules(final List<JsonNode> rules,
                                           final Map<String, Double> values) {
        if (rules == null || rules.isEmpty()) {
            return new EvaluationResult(0, List.of(), List.of());
        }
        final Map<String, Double> safeValues = values == null ? Map.of() : values;
        final List<Violation> violations = new ArrayList<>();
        final List<DeferredRule> deferred = new ArrayList<>();
        int evaluated = 0;

        for (final JsonNode rule : rules) {
            if (rule == null || !rule.isObject()) {
                continue;
            }
            final String uid = rule.path("id").asText("unknown");
            final String name = rule.path("displayName").asText(rule.path("name").asText(uid));
            final String operator = rule.path("operator").asText("").toLowerCase(Locale.ROOT);
            final String importance = rule.path("importance").asText("MEDIUM").toUpperCase(Locale.ROOT);
            final String instruction = rule.path("instruction").asText("");
            final JsonNode leftSide = rule.path("leftSide");
            final JsonNode rightSide = rule.path("rightSide");
            final String leftExpr = leftSide.path("expression").asText("").trim();
            final String rightExpr = rightSide.path("expression").asText("").trim();

            if (leftExpr.isEmpty() || rightExpr.isEmpty()) {
                deferred.add(new DeferredRule(uid, name, "Missing leftSide or rightSide expression"));
                continue;
            }
            if (!isSupportedOperator(operator)) {
                deferred.add(new DeferredRule(uid, name, "Unsupported operator: " + operator));
                continue;
            }
            if (UNSUPPORTED_REF.matcher(leftExpr).find() || UNSUPPORTED_REF.matcher(rightExpr).find()) {
                deferred.add(new DeferredRule(uid, name,
                        "Expression uses central-only DHIS2 tokens or functions"));
                continue;
            }

            final Set<String> leftRefs = extractDataElements(leftExpr);
            final Set<String> rightRefs = extractDataElements(rightExpr);
            final Set<String> allRefs = new LinkedHashSet<>(leftRefs);
            allRefs.addAll(rightRefs);

            // Skip rules completely unrelated to the supplied aggregate values.
            if (!allRefs.isEmpty() && !hasAnyValueFor(allRefs, safeValues)) {
                continue;
            }

            final String primaryDe = allRefs.isEmpty() ? null : allRefs.iterator().next();

            if ("compulsory_pair".equals(operator) || "exclusive_pair".equals(operator)) {
                evaluated++;
                final boolean leftPresent = hasAnyValueFor(leftRefs, safeValues);
                final boolean rightPresent = hasAnyValueFor(rightRefs, safeValues);
                final boolean valid = "compulsory_pair".equals(operator)
                        ? (leftPresent == rightPresent)
                        : !(leftPresent && rightPresent);
                if (!valid) {
                    final String msg = !instruction.isBlank() ? instruction
                            : name + " failed (" + operator + ")";
                    violations.add(new Violation(uid, name, importance, operator,
                            leftPresent ? 1.0 : 0.0, rightPresent ? 1.0 : 0.0, msg, primaryDe));
                }
                continue;
            }

            final SideEval leftVal;
            final SideEval rightVal;
            try {
                leftVal = evalSide(leftExpr,
                        leftSide.path("missingValueStrategy").asText("SKIP_IF_ANY_VALUE_MISSING"),
                        safeValues);
                rightVal = evalSide(rightExpr,
                        rightSide.path("missingValueStrategy").asText("SKIP_IF_ANY_VALUE_MISSING"),
                        safeValues);
            } catch (IllegalArgumentException ex) {
                LOG.debug("deferring validationRule {}: {}", uid, ex.getMessage());
                deferred.add(new DeferredRule(uid, name, "Parse error: " + ex.getMessage()));
                continue;
            }

            if (leftVal.skipped || rightVal.skipped) {
                continue;
            }
            evaluated++;
            if (!compare(leftVal.value, rightVal.value, operator)) {
                final String msg = !instruction.isBlank()
                        ? instruction
                        : String.format(Locale.ROOT, "%s failed (left=%.2f, right=%.2f, operator=%s)",
                                name, leftVal.value, rightVal.value, operator);
                violations.add(new Violation(uid, name, importance, operator,
                        leftVal.value, rightVal.value, msg, primaryDe));
            }
        }

        return new EvaluationResult(evaluated, violations, deferred);
    }

    private static boolean isSupportedOperator(final String op) {
        return switch (op) {
            case "equal_to", "not_equal_to",
                 "greater_than", "greater_than_or_equal_to",
                 "less_than", "less_than_or_equal_to",
                 "compulsory_pair", "exclusive_pair" -> true;
            default -> false;
        };
    }

    private static boolean compare(final double left, final double right, final String op) {
        return switch (op) {
            case "equal_to" -> Math.abs(left - right) <= EPSILON;
            case "not_equal_to" -> Math.abs(left - right) > EPSILON;
            case "greater_than" -> left > right + EPSILON;
            case "greater_than_or_equal_to" -> left >= right - EPSILON;
            case "less_than" -> left < right - EPSILON;
            case "less_than_or_equal_to" -> left <= right + EPSILON;
            default -> true;
        };
    }

    private static Set<String> extractDataElements(final String expr) {
        final Set<String> refs = new LinkedHashSet<>();
        final Matcher m = DE_REF.matcher(expr);
        while (m.find()) {
            final String de = m.group(1);
            final String coc = m.group(2);
            refs.add(coc != null && !coc.isEmpty() ? de + "." + coc : de);
        }
        return refs;
    }

    private static boolean hasAnyValueFor(final Set<String> refs, final Map<String, Double> values) {
        for (final String ref : refs) {
            if (lookupValue(ref, values) != null) {
                return true;
            }
        }
        return false;
    }

    private static Double lookupValue(final String ref, final Map<String, Double> values) {
        if (values.containsKey(ref)) {
            return values.get(ref);
        }
        final int dot = ref.indexOf('.');
        if (dot > 0) {
            // Exact DE.COC not found; check bare DE fallback if unambiguous
            final String bare = ref.substring(0, dot);
            if (values.containsKey(bare)) {
                return values.get(bare);
            }
            return null;
        }
        // Bare DE reference: sum all matching DE.* entries if present
        double sum = 0.0;
        boolean found = false;
        final String prefix = ref + ".";
        for (final Map.Entry<String, Double> e : values.entrySet()) {
            if (e.getKey().startsWith(prefix) && e.getValue() != null) {
                sum += e.getValue();
                found = true;
            }
        }
        return found ? sum : null;
    }

    private record SideEval(boolean skipped, double value) { }

    private static SideEval evalSide(final String expr, final String strategy,
                                      final Map<String, Double> values) {
        final String strat = strategy == null ? "SKIP_IF_ANY_VALUE_MISSING"
                : strategy.toUpperCase(Locale.ROOT);
        final Matcher m = DE_REF.matcher(expr);
        final StringBuffer sb = new StringBuffer();
        int totalRefs = 0;
        int missingRefs = 0;
        while (m.find()) {
            totalRefs++;
            final String de = m.group(1);
            final String coc = m.group(2);
            final String ref = coc != null && !coc.isEmpty() ? de + "." + coc : de;
            final Double val = lookupValue(ref, values);
            if (val == null) {
                missingRefs++;
                m.appendReplacement(sb, "0.0");
            } else {
                m.appendReplacement(sb, Double.toString(val));
            }
        }
        m.appendTail(sb);

        if (totalRefs > 0) {
            if ("SKIP_IF_ANY_VALUE_MISSING".equals(strat) && missingRefs > 0) {
                return new SideEval(true, 0.0);
            }
            if ("SKIP_IF_ALL_VALUES_MISSING".equals(strat) && missingRefs == totalRefs) {
                return new SideEval(true, 0.0);
            }
        }
        final double v = new ArithmeticParser(sb.toString()).parse();
        return new SideEval(false, v);
    }

    /** Minimal recursive-descent arithmetic parser for DHIS2 validation expressions. */
    private static final class ArithmeticParser {
        private final String input;
        private int pos;

        ArithmeticParser(final String input) {
            this.input = input;
        }

        double parse() {
            final double v = parseExpr();
            skipWs();
            if (pos < input.length()) {
                throw new IllegalArgumentException("Unexpected token at position " + pos + ": "
                        + input.substring(pos));
            }
            return v;
        }

        private double parseExpr() {
            double v = parseTerm();
            while (true) {
                skipWs();
                if (match('+')) {
                    v += parseTerm();
                } else if (match('-')) {
                    v -= parseTerm();
                } else {
                    return v;
                }
            }
        }

        private double parseTerm() {
            double v = parseFactor();
            while (true) {
                skipWs();
                if (match('*')) {
                    v *= parseFactor();
                } else if (match('/')) {
                    final double denom = parseFactor();
                    v = Math.abs(denom) <= EPSILON ? 0.0 : v / denom;
                } else {
                    return v;
                }
            }
        }

        private double parseFactor() {
            skipWs();
            if (match('+')) {
                return parseFactor();
            }
            if (match('-')) {
                return -parseFactor();
            }
            if (match('(')) {
                final double v = parseExpr();
                skipWs();
                if (!match(')')) {
                    throw new IllegalArgumentException("Missing closing parenthesis");
                }
                return v;
            }
            final int start = pos;
            while (pos < input.length()
                    && (Character.isDigit(input.charAt(pos)) || input.charAt(pos) == '.')) {
                pos++;
            }
            if (start == pos) {
                throw new IllegalArgumentException("Expected number at position " + pos);
            }
            return Double.parseDouble(input.substring(start, pos));
        }

        private void skipWs() {
            while (pos < input.length() && Character.isWhitespace(input.charAt(pos))) {
                pos++;
            }
        }

        private boolean match(final char expected) {
            if (pos < input.length() && input.charAt(pos) == expected) {
                pos++;
                return true;
            }
            return false;
        }
    }

    /** Convenience helper: extract numeric aggregate values from a list of
     *  JSON contribution payloads ({@code dataValues[]}). */
    public static Map<String, Double> extractAggregateValues(final List<JsonNode> payloads) {
        final Map<String, Double> values = new HashMap<>();
        if (payloads == null) {
            return values;
        }
        for (final JsonNode payload : payloads) {
            if (payload == null) {
                continue;
            }
            final JsonNode arr = payload.path("dataValues");
            if (!arr.isArray()) {
                continue;
            }
            for (final JsonNode dv : arr) {
                final String de = dv.path("dataElement").asText("");
                final String coc = dv.path("categoryOptionCombo").asText("");
                final String rawVal = dv.path("value").asText("");
                if (de.isEmpty() || rawVal.isEmpty()) {
                    continue;
                }
                try {
                    final double num = Double.parseDouble(rawVal.trim());
                    final String key = coc.isEmpty() ? de : de + "." + coc;
                    values.put(key, num);
                } catch (NumberFormatException ignored) {
                    // Non-numeric data elements are not part of numeric validation rules.
                }
            }
        }
        return values;
    }
}
