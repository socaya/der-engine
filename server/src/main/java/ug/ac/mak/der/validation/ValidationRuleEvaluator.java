package ug.ac.mak.der.validation;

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
    /* Gap-#9 — only indicator / program-indicator / reporting-rate /
     * org-unit-group tokens remain deferred. The function names
     * previously flagged here (if, isNull, isNotNull, firstNonNull,
     * greatest, least, log, log10, avg, stdDev, median,
     * percentileCont) are now evaluated locally by
     * {@link #expandFunctions}. */
    private static final Pattern UNSUPPORTED_REF =
            Pattern.compile("\\b(?:[AIR]|OUG)\\{[^}]+\\}");
    /* Gap-#9 — an innermost function call: a supported function name
     * followed by a parenthesised arg list that contains no further
     * parentheses. Repeated application resolves nested calls from
     * the inside out. */
    private static final Pattern INNERMOST_FN = Pattern.compile(
            "\\b(if|isNull|isNotNull|firstNonNull|greatest|least|log|log10"
          + "|avg|stdDev|median|percentileCont)"
          + "\\(([^()]*)\\)");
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

    /* ──────────────────────────────────────────────────────────────
     * Gap-#9 — statistical / null-handling function expansion.
     * Rewrites the expression so every supported function call
     * becomes a literal number the arithmetic parser can consume.
     * Supported functions:
     *   isNull(#{ref})             → 1.0 if the ref is missing from
     *                                the values map, else 0.0.
     *   isNotNull(#{ref})          → inverse of isNull.
     *   firstNonNull(a, b, ...)    → first non-null arg (0.0 if all
     *                                missing).
     *   greatest(a, b, ...)        → max of non-null args.
     *   least(a, b, ...)           → min of non-null args.
     *   avg(a, b, ...)             → arithmetic mean of non-null args.
     *   stdDev(a, b, ...)          → sample standard deviation.
     *   median(a, b, ...)          → median of non-null args.
     *   percentileCont(q, a, ...)  → continuous percentile at
     *                                quantile q (0..1).
     *   log(x)                     → natural log; log of 0 or
     *                                negative is 0.0 (DHIS2 behaviour).
     *   log10(x)                   → base-10 log, same 0-guard.
     *   if(cond, t, f)             → t when cond != 0 and not null,
     *                                else f. cond may be an
     *                                arithmetic expression (resolved
     *                                by the inner parser).
     * Each arg is itself an arithmetic sub-expression; evaluation is
     * recursive via {@link ArithmeticParser#parse} so the args can
     * contain {@code +} / {@code -} / {@code *} / nested function
     * calls. Args that resolve to a missing data-element produce
     * null (not 0), which lets the aggregates ignore the gap. */
    private static String expandFunctions(final String input,
                                            final Map<String, Double> values) {
        String expr = input;
        for (int guard = 0; guard < 128; guard++) {
            final Matcher m = INNERMOST_FN.matcher(expr);
            if (!m.find()) {
                return expr;
            }
            final String name = m.group(1);
            final String argsRaw = m.group(2);
            final List<Double> args = evalArgs(argsRaw, values);
            final double result = applyFn(name, argsRaw, args, values);
            expr = expr.substring(0, m.start())
                    + Double.toString(result)
                    + expr.substring(m.end());
        }
        /* If we hit the guard, something looks pathological (likely a
         * crafted payload) — surface as an unparseable expression and
         * let the outer catch mark the rule DEFERRED. */
        throw new IllegalStateException("function expansion exceeded depth guard");
    }

    /** Split a function's raw arg list on top-level commas (so a
     *  nested arithmetic expression like {@code #{a} * 2, #{b}} is
     *  split into two args). Each arg is then evaluated via the
     *  arithmetic parser (after re-substituting its own refs).
     *  Missing refs produce null. */
    private static List<Double> evalArgs(final String argsRaw,
                                           final Map<String, Double> values) {
        if (argsRaw == null || argsRaw.isBlank()) {
            return List.of();
        }
        final List<String> parts = splitTopLevel(argsRaw);
        final List<Double> out = new ArrayList<>(parts.size());
        for (final String part : parts) {
            out.add(evalArg(part.trim(), values));
        }
        return out;
    }

    /** Evaluate a single function-arg expression. Returns null if any
     *  {@code #{ref}} inside resolved to missing — the containing
     *  function uses this signal to skip the arg in aggregates. */
    private static Double evalArg(final String part, final Map<String, Double> values) {
        if (part.isEmpty()) {
            return null;
        }
        final Matcher m = DE_REF.matcher(part);
        boolean missing = false;
        final StringBuffer sb = new StringBuffer();
        while (m.find()) {
            final String de = m.group(1);
            final String coc = m.group(2);
            final String ref = coc != null && !coc.isEmpty() ? de + "." + coc : de;
            final Double val = lookupValue(ref, values);
            if (val == null) {
                missing = true;
                m.appendReplacement(sb, "0.0");
            } else {
                m.appendReplacement(sb, Double.toString(val));
            }
        }
        m.appendTail(sb);
        if (missing) {
            return null;
        }
        try {
            return new ArithmeticParser(sb.toString()).parse();
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static List<String> splitTopLevel(final String s) {
        final List<String> out = new ArrayList<>();
        int depth = 0;
        int last = 0;
        for (int i = 0; i < s.length(); i++) {
            final char c = s.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
            } else if (c == ',' && depth == 0) {
                out.add(s.substring(last, i));
                last = i + 1;
            }
        }
        out.add(s.substring(last));
        return out;
    }

    /** Apply one function. {@code argsRaw} is only inspected for
     *  {@code isNull}/{@code isNotNull} which care about the raw
     *  reference text (to detect missing refs); all others operate
     *  on the already-resolved numeric args. */
    private static double applyFn(final String name, final String argsRaw,
                                     final List<Double> args,
                                     final Map<String, Double> values) {
        switch (name) {
            case "isNull":
            case "isNotNull": {
                final List<String> parts = splitTopLevel(argsRaw);
                if (parts.size() != 1) {
                    return 0.0;
                }
                final Matcher ref = DE_REF.matcher(parts.get(0).trim());
                final boolean missing = ref.find()
                        && lookupValue(ref.group(2) == null || ref.group(2).isEmpty()
                                ? ref.group(1)
                                : ref.group(1) + "." + ref.group(2), values) == null;
                final boolean nullResult = "isNull".equals(name) == missing;
                return nullResult ? 1.0 : 0.0;
            }
            case "firstNonNull":
                for (final Double a : args) {
                    if (a != null) {
                        return a;
                    }
                }
                return 0.0;
            case "greatest": {
                Double max = null;
                for (final Double a : args) {
                    if (a == null) {
                        continue;
                    }
                    if (max == null || a > max) {
                        max = a;
                    }
                }
                return max == null ? 0.0 : max;
            }
            case "least": {
                Double min = null;
                for (final Double a : args) {
                    if (a == null) {
                        continue;
                    }
                    if (min == null || a < min) {
                        min = a;
                    }
                }
                return min == null ? 0.0 : min;
            }
            case "avg": {
                double sum = 0.0;
                int count = 0;
                for (final Double a : args) {
                    if (a == null) {
                        continue;
                    }
                    sum += a;
                    count++;
                }
                return count == 0 ? 0.0 : sum / count;
            }
            case "stdDev": {
                final List<Double> xs = new ArrayList<>();
                for (final Double a : args) {
                    if (a != null) {
                        xs.add(a);
                    }
                }
                if (xs.size() < 2) {
                    return 0.0;
                }
                double mean = 0.0;
                for (final Double x : xs) {
                    mean += x;
                }
                mean /= xs.size();
                double sqSum = 0.0;
                for (final Double x : xs) {
                    final double d = x - mean;
                    sqSum += d * d;
                }
                return Math.sqrt(sqSum / (xs.size() - 1));
            }
            case "median": {
                final List<Double> xs = new ArrayList<>();
                for (final Double a : args) {
                    if (a != null) {
                        xs.add(a);
                    }
                }
                if (xs.isEmpty()) {
                    return 0.0;
                }
                java.util.Collections.sort(xs);
                final int mid = xs.size() / 2;
                return xs.size() % 2 == 1
                        ? xs.get(mid)
                        : (xs.get(mid - 1) + xs.get(mid)) / 2.0;
            }
            case "percentileCont": {
                if (args.size() < 2 || args.get(0) == null) {
                    return 0.0;
                }
                final double q = Math.max(0.0, Math.min(1.0, args.get(0)));
                final List<Double> xs = new ArrayList<>();
                for (int i = 1; i < args.size(); i++) {
                    if (args.get(i) != null) {
                        xs.add(args.get(i));
                    }
                }
                if (xs.isEmpty()) {
                    return 0.0;
                }
                java.util.Collections.sort(xs);
                /* PostgreSQL-compatible linear interpolation. */
                final double pos = q * (xs.size() - 1);
                final int lo = (int) Math.floor(pos);
                final int hi = (int) Math.ceil(pos);
                if (lo == hi) {
                    return xs.get(lo);
                }
                return xs.get(lo) + (pos - lo) * (xs.get(hi) - xs.get(lo));
            }
            case "log": {
                if (args.isEmpty() || args.get(0) == null || args.get(0) <= 0) {
                    return 0.0;
                }
                return Math.log(args.get(0));
            }
            case "log10": {
                if (args.isEmpty() || args.get(0) == null || args.get(0) <= 0) {
                    return 0.0;
                }
                return Math.log10(args.get(0));
            }
            case "if": {
                /* if(cond, then, else) — cond is non-zero && not null
                 * → then, otherwise → else. Nulls map to 0.0 on both
                 * branches so the surrounding arithmetic doesn't
                 * explode. */
                if (args.size() != 3) {
                    return 0.0;
                }
                final boolean truthy = args.get(0) != null && args.get(0) != 0.0;
                final Double branch = truthy ? args.get(1) : args.get(2);
                return branch == null ? 0.0 : branch;
            }
            default:
                /* Unreachable given INNERMOST_FN whitelist. */
                return 0.0;
        }
    }

    private record SideEval(boolean skipped, double value) { }

    private static SideEval evalSide(final String expr, final String strategy,
                                      final Map<String, Double> values) {
        final String strat = strategy == null ? "SKIP_IF_ANY_VALUE_MISSING"
                : strategy.toUpperCase(Locale.ROOT);
        /* Gap-#9 — expand supported statistical / null-handling
         * functions into their numeric result BEFORE the arithmetic
         * parser sees the expression. Innermost calls resolve first
         * so nested forms (e.g. greatest(#{a}, log(#{b}))) collapse
         * correctly. isNull / isNotNull consult the raw values map
         * so they can distinguish "present and zero" from "missing". */
        final String expanded = expandFunctions(expr, values);
        final Matcher m = DE_REF.matcher(expanded);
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
