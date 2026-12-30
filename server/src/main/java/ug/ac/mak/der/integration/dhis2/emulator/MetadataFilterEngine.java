package ug.ac.mak.der.integration.dhis2.emulator;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Reusable DHIS2 Web API metadata filter, search, sort, and paging engine
 * operating over {@link JsonNode} object lists.
 *
 * <p>Covers the filter grammar every official DHIS2 core app emits via
 * {@code @dhis2/app-runtime}: {@code field:op:value} with dot-path
 * traversal across nested objects and arrays, {@code identifiable:token:q},
 * {@code id:in:[a,b,c]}, {@code rootJunction=AND|OR}, {@code query=},
 * {@code order=field:asc|desc}, and {@code paging=false}.</p>
 */
public final class MetadataFilterEngine {

    private MetadataFilterEngine() { }

    public static List<JsonNode> filter(final List<JsonNode> rows,
                                        final List<String> filters,
                                        final String rootJunction,
                                        final String query) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        final boolean hasFilters = filters != null && !filters.isEmpty();
        final boolean hasQuery = query != null && !query.isBlank();
        if (!hasFilters && !hasQuery) {
            return new ArrayList<>(rows);
        }
        final boolean orMode = "OR".equalsIgnoreCase(rootJunction);
        final String qLower = hasQuery ? query.trim().toLowerCase(Locale.ROOT) : null;
        final List<JsonNode> out = new ArrayList<>(rows.size());
        for (final JsonNode node : rows) {
            if (node == null) {
                continue;
            }
            if (hasQuery && !matchesIdentifiableToken(node, qLower)) {
                continue;
            }
            if (hasFilters && !matchesFilters(node, filters, orMode)) {
                continue;
            }
            out.add(node);
        }
        return out;
    }

    public static List<JsonNode> sort(final List<JsonNode> rows, final List<String> orders) {
        if (rows == null || rows.size() <= 1 || orders == null || orders.isEmpty()) {
            return rows == null ? List.of() : rows;
        }
        final List<JsonNode> copy = new ArrayList<>(rows);
        Comparator<JsonNode> combined = null;
        for (final String spec : orders) {
            if (spec == null || spec.isBlank()) {
                continue;
            }
            final String[] parts = spec.split(":", 2);
            final String field = parts[0].trim();
            final String dir = parts.length > 1 ? parts[1].trim().toLowerCase(Locale.ROOT) : "asc";
            final boolean desc = "desc".equals(dir) || "idesc".equals(dir);
            final boolean ci = dir.startsWith("i")
                    || "displayName".equals(field)
                    || "name".equals(field)
                    || "shortName".equals(field)
                    || "displayShortName".equals(field);
            Comparator<JsonNode> cmp = (a, b) -> {
                final String va = sortKeyText(a, field);
                final String vb = sortKeyText(b, field);
                if (va == null && vb == null) {
                    return 0;
                }
                if (va == null) {
                    return 1;
                }
                if (vb == null) {
                    return -1;
                }
                return ci ? va.compareToIgnoreCase(vb) : va.compareTo(vb);
            };
            if (desc) {
                cmp = cmp.reversed();
            }
            combined = combined == null ? cmp : combined.thenComparing(cmp);
        }
        if (combined != null) {
            copy.sort(combined);
        }
        return copy;
    }

    public static Map<String, Object> paginate(final String resourceKey,
                                               final List<JsonNode> rows,
                                               final boolean paging,
                                               final int page,
                                               final int pageSize) {
        final Map<String, Object> body = new LinkedHashMap<>();
        if (!paging) {
            body.put(resourceKey, rows);
            return body;
        }
        final int safeSize = Math.max(1, Math.min(pageSize, 500));
        final int safePage = Math.max(1, page);
        final int total = rows.size();
        final int from = Math.min((safePage - 1) * safeSize, total);
        final int to = Math.min(from + safeSize, total);
        final List<JsonNode> slice = rows.subList(from, to);
        final Map<String, Object> pager = new LinkedHashMap<>();
        pager.put("page", safePage);
        pager.put("pageSize", safeSize);
        pager.put("total", total);
        pager.put("pageCount", (int) Math.ceil(total / (double) safeSize));
        body.put("pager", pager);
        body.put(resourceKey, new ArrayList<>(slice));
        return body;
    }

    /**
     * Post-process a list of DHIS2 metadata objects before returning:
     * rewrites stale upstream central {@code href} URLs to relative {@code /api/...}
     * paths and honours both top-level and nested {@code src~rename(dst)}
     * directives in {@code fields} (e.g. {@code favorite~rename(starred)},
     * {@code dashboardItems[width~rename(w),height~rename(h),visualization[displayName~rename(name)]]}).
     */
    public static List<JsonNode> postProcess(final List<JsonNode> rows, final String fields) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        final RenameSpec spec = (fields != null
                && (fields.contains("~rename(") || fields.contains("~size")))
                ? parseRenameSpec(fields)
                : RenameSpec.EMPTY;
        final List<JsonNode> out = new ArrayList<>(rows.size());
        for (final JsonNode node : rows) {
            out.add(postProcessNode(node, spec));
        }
        return out;
    }

    /** Single-object variant of {@link #postProcess(List, String)}. */
    public static JsonNode postProcessSingle(final JsonNode node, final String fields) {
        if (node == null) {
            return null;
        }
        final RenameSpec spec = (fields != null
                && (fields.contains("~rename(") || fields.contains("~size")))
                ? parseRenameSpec(fields)
                : RenameSpec.EMPTY;
        return postProcessNode(node, spec);
    }

    /**
     * Honour DHIS2 {@code src~rename(dst)} directives inside a
     * {@code fields=...} parameter (e.g. {@code displayName~rename(name)},
     * {@code dimensionItem~rename(id)}) without stripping sibling properties.
     */
    public static List<JsonNode> applyFieldRenames(final List<JsonNode> rows,
                                                   final String fields) {
        return postProcess(rows, fields);
    }

    private static JsonNode postProcessNode(final JsonNode node, final RenameSpec spec) {
        if (node == null) {
            return null;
        }
        if (node.isArray()) {
            if (spec.isEmpty()) {
                return node;
            }
            final com.fasterxml.jackson.databind.node.ArrayNode arr =
                    ((com.fasterxml.jackson.databind.node.ArrayNode) node).deepCopy();
            for (int i = 0; i < arr.size(); i++) {
                arr.set(i, postProcessNode(arr.get(i), spec));
            }
            return arr;
        }
        if (!node.isObject()) {
            return node;
        }
        final String href = node.path("href").asText("");
        final String rewrittenHref = rewriteCentralHref(href);
        final boolean needHrefRewrite = rewrittenHref != null;
        final boolean needRename = !spec.isEmpty();
        final boolean needNameFallback = !node.hasNonNull("name") && node.hasNonNull("displayName");
        final boolean needDisplayFallback = !node.hasNonNull("displayName") && node.hasNonNull("name");
        if (!needHrefRewrite && !needRename && !needNameFallback && !needDisplayFallback) {
            return node;
        }
        final com.fasterxml.jackson.databind.node.ObjectNode copy =
                (com.fasterxml.jackson.databind.node.ObjectNode) node.deepCopy();
        if (needHrefRewrite) {
            copy.put("href", rewrittenHref);
        }
        if (needNameFallback) {
            copy.set("name", node.get("displayName"));
        }
        if (needDisplayFallback) {
            copy.set("displayName", node.get("name"));
        }
        for (final String[] pair : spec.renames) {
            final JsonNode val = copy.get(pair[0]);
            if (val != null && !val.isNull()) {
                copy.set(pair[1], val);
            }
        }
        for (final String[] sizePair : spec.sizes) {
            final JsonNode val = copy.get(sizePair[0]);
            if (val != null) {
                final int sz = val.isArray() || val.isObject() ? val.size()
                        : val.isTextual() ? val.asText().length() : 0;
                copy.put(sizePair[1], sz);
            } else {
                copy.put(sizePair[1], 0);
            }
        }
        for (final Map.Entry<String, RenameSpec> child : spec.children.entrySet()) {
            final JsonNode childNode = copy.get(child.getKey());
            if (childNode != null && !childNode.isNull()) {
                copy.set(child.getKey(), postProcessNode(childNode, child.getValue()));
            }
        }
        return copy;
    }

    private static final class RenameSpec {
        static final RenameSpec EMPTY = new RenameSpec(List.of(), List.of(), Map.of());
        final List<String[]> renames;
        final List<String[]> sizes;
        final Map<String, RenameSpec> children;

        RenameSpec(final List<String[]> renames,
                   final List<String[]> sizes,
                   final Map<String, RenameSpec> children) {
            this.renames = renames;
            this.sizes = sizes;
            this.children = children;
        }

        boolean isEmpty() {
            return renames.isEmpty() && sizes.isEmpty() && children.isEmpty();
        }
    }

    private static RenameSpec parseRenameSpec(final String fields) {
        if (fields == null || (!fields.contains("~rename(") && !fields.contains("~size"))) {
            return RenameSpec.EMPTY;
        }
        final List<String[]> renames = new ArrayList<>();
        final List<String[]> sizes = new ArrayList<>();
        final Map<String, RenameSpec> children = new LinkedHashMap<>();
        int depth = 0;
        final StringBuilder token = new StringBuilder();
        for (int i = 0; i <= fields.length(); i++) {
            final char c = i < fields.length() ? fields.charAt(i) : ',';
            if (c == '[') {
                depth++;
                token.append(c);
            } else if (c == ']') {
                depth = Math.max(0, depth - 1);
                token.append(c);
            } else if (c == ',' && depth == 0) {
                final String part = token.toString().trim();
                token.setLength(0);
                if (part.isEmpty() || (!part.contains("~rename(") && !part.contains("~size"))) {
                    continue;
                }
                final int bracket = part.indexOf('[');
                if (bracket > 0 && part.endsWith("]")) {
                    String key = part.substring(0, bracket).trim();
                    final int renameBeforeBracket = key.indexOf("~rename(");
                    if (renameBeforeBracket > 0) {
                        final int end = key.indexOf(')', renameBeforeBracket + 8);
                        if (end > renameBeforeBracket + 8) {
                            final String src = key.substring(0, renameBeforeBracket).trim();
                            final String dst = key.substring(renameBeforeBracket + 8, end).trim();
                            if (!src.isEmpty() && !dst.isEmpty()) {
                                renames.add(new String[]{src, dst});
                            }
                            key = dst;
                        }
                    }
                    final String inner = part.substring(bracket + 1, part.length() - 1);
                    final RenameSpec childSpec = parseRenameSpec(inner);
                    if (!childSpec.isEmpty() && !key.isEmpty()) {
                        children.put(key, childSpec);
                    }
                } else {
                    final int sizeIdx = part.indexOf("~size");
                    final int renIdx = part.indexOf("~rename(");
                    if (sizeIdx > 0) {
                        final String src = part.substring(0, sizeIdx).trim();
                        String dst = src;
                        if (renIdx > sizeIdx) {
                            final int end = part.indexOf(')', renIdx + 8);
                            if (end > renIdx + 8) {
                                dst = part.substring(renIdx + 8, end).trim();
                            }
                        }
                        if (!src.isEmpty() && !dst.isEmpty() && !src.contains("[")) {
                            sizes.add(new String[]{src, dst});
                        }
                    } else if (renIdx > 0) {
                        final int end = part.indexOf(')', renIdx + 8);
                        if (end > renIdx + 8) {
                            final String src = part.substring(0, renIdx).trim();
                            final String dst = part.substring(renIdx + 8, end).trim();
                            if (!src.isEmpty() && !dst.isEmpty() && !src.contains("[")) {
                                renames.add(new String[]{src, dst});
                            }
                        }
                    }
                }
            } else {
                token.append(c);
            }
        }
        return (renames.isEmpty() && sizes.isEmpty() && children.isEmpty())
                ? RenameSpec.EMPTY
                : new RenameSpec(renames, sizes, children);
    }

    private static String rewriteCentralHref(final String href) {
        if (href == null || href.isEmpty()) {
            return null;
        }
        if (!href.startsWith("http://") && !href.startsWith("https://")) {
            return null;
        }
        final int apiIdx = href.indexOf("/api/");
        if (apiIdx < 0) {
            return null;
        }
        return href.substring(apiIdx);
    }

    private static String sortKeyText(final JsonNode node, final String field) {
        final String direct = firstText(node, field);
        if (direct != null && !direct.isEmpty()) {
            return direct;
        }
        if ("displayName".equals(field)) {
            return firstText(node, "name");
        }
        if ("name".equals(field)) {
            return firstText(node, "displayName");
        }
        if ("displayShortName".equals(field)) {
            final String sn = firstText(node, "shortName");
            return sn != null ? sn : firstText(node, "displayName");
        }
        return direct;
    }

    private static boolean matchesFilters(final JsonNode node,
                                          final List<String> filters,
                                          final boolean orMode) {
        boolean anyEvaluated = false;
        for (final String raw : filters) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            final String[] parts = raw.split(":", 3);
            if (parts.length < 2) {
                continue;
            }
            final String field = parts[0].trim();
            final String op = parts[1].trim();
            final String value = parts.length >= 3 ? parts[2].trim() : "";
            final boolean matched = matchSingle(node, field, op, value);
            anyEvaluated = true;
            if (orMode && matched) {
                return true;
            }
            if (!orMode && !matched) {
                return false;
            }
        }
        return !orMode || !anyEvaluated;
    }

    private static boolean matchSingle(final JsonNode node,
                                       final String field,
                                       final String op,
                                       final String value) {
        if ("identifiable".equals(field)) {
            if ("token".equals(op) || "ilike".equals(op) || "like".equals(op)) {
                return matchesIdentifiableToken(node, value.toLowerCase(Locale.ROOT));
            }
            if ("eq".equals(op)) {
                final String v = value.toLowerCase(Locale.ROOT);
                return eqAny(node, v, "id", "code", "name", "displayName", "shortName");
            }
            return true;
        }
        final List<JsonNode> targets = extractValues(node, field.split("\\."), 0);
        return switch (op) {
            case "null" -> targets.isEmpty() || targets.stream().allMatch(JsonNode::isNull);
            case "!null" -> targets.stream().anyMatch(t -> t != null && !t.isNull());
            case "empty" -> targets.isEmpty()
                    || targets.stream().allMatch(t -> t.isNull()
                            || (t.isArray() && t.isEmpty())
                            || (t.isTextual() && t.asText().isEmpty()));
            case "!empty" -> targets.stream().anyMatch(t -> !t.isNull()
                    && (!t.isArray() || !t.isEmpty())
                    && (!t.isTextual() || !t.asText().isEmpty()));
            case "eq" -> targets.stream().anyMatch(t -> equalsScalar(t, value, false));
            case "ieq" -> targets.stream().anyMatch(t -> equalsScalar(t, value, true));
            case "!eq", "ne" -> targets.stream().noneMatch(t -> equalsScalar(t, value, false));
            case "like" -> targets.stream().anyMatch(t -> scalarText(t).contains(value));
            case "!like" -> targets.stream().noneMatch(t -> scalarText(t).contains(value));
            case "ilike" -> {
                final String lv = value.toLowerCase(Locale.ROOT);
                yield targets.stream().anyMatch(t ->
                        scalarText(t).toLowerCase(Locale.ROOT).contains(lv));
            }
            case "!ilike" -> {
                final String lv = value.toLowerCase(Locale.ROOT);
                yield targets.stream().noneMatch(t ->
                        scalarText(t).toLowerCase(Locale.ROOT).contains(lv));
            }
            case "$like" -> targets.stream().anyMatch(t -> scalarText(t).startsWith(value));
            case "$ilike" -> {
                final String lv = value.toLowerCase(Locale.ROOT);
                yield targets.stream().anyMatch(t ->
                        scalarText(t).toLowerCase(Locale.ROOT).startsWith(lv));
            }
            case "like$" -> targets.stream().anyMatch(t -> scalarText(t).endsWith(value));
            case "ilike$" -> {
                final String lv = value.toLowerCase(Locale.ROOT);
                yield targets.stream().anyMatch(t ->
                        scalarText(t).toLowerCase(Locale.ROOT).endsWith(lv));
            }
            case "token" -> {
                final String[] tokens = value.toLowerCase(Locale.ROOT).split("\\s+");
                yield targets.stream().anyMatch(t -> {
                    final String s = scalarText(t).toLowerCase(Locale.ROOT);
                    for (final String tok : tokens) {
                        if (!tok.isEmpty() && !s.contains(tok)) {
                            return false;
                        }
                    }
                    return true;
                });
            }
            case "in" -> {
                final Set<String> allowed = parseBracketList(value);
                yield targets.stream().anyMatch(t -> allowed.contains(scalarText(t)));
            }
            case "!in" -> {
                final Set<String> disallowed = parseBracketList(value);
                yield targets.stream().noneMatch(t -> disallowed.contains(scalarText(t)));
            }
            case "gt" -> compareNumericOrText(targets, value) > 0;
            case "ge", "gte" -> compareNumericOrText(targets, value) >= 0;
            case "lt" -> compareNumericOrText(targets, value) < 0;
            case "le", "lte" -> compareNumericOrText(targets, value) <= 0;
            default -> true;
        };
    }

    private static int compareNumericOrText(final List<JsonNode> targets, final String value) {
        if (targets.isEmpty()) {
            return Integer.MIN_VALUE;
        }
        final String left = scalarText(targets.get(0));
        try {
            return Double.compare(Double.parseDouble(left), Double.parseDouble(value));
        } catch (final NumberFormatException ex) {
            return left.compareTo(value);
        }
    }

    private static boolean equalsScalar(final JsonNode t, final String value, final boolean ignoreCase) {
        if (t == null || t.isNull()) {
            return false;
        }
        final String text = scalarText(t);
        return ignoreCase ? text.equalsIgnoreCase(value) : text.equals(value);
    }

    private static String scalarText(final JsonNode t) {
        if (t == null || t.isNull()) {
            return "";
        }
        return t.isTextual() ? t.asText() : t.asText("");
    }

    private static Set<String> parseBracketList(final String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.startsWith("[") && s.endsWith("]") && s.length() >= 2) {
            s = s.substring(1, s.length() - 1);
        }
        final Set<String> out = new LinkedHashSet<>();
        for (final String part : s.split(",")) {
            final String t = part.trim();
            if (!t.isEmpty()) {
                out.add(t);
            }
        }
        return out;
    }

    private static boolean matchesIdentifiableToken(final JsonNode node, final String queryLower) {
        if (queryLower == null || queryLower.isBlank()) {
            return true;
        }
        final String[] tokens = queryLower.split("\\s+");
        final StringBuilder hay = new StringBuilder();
        for (final String key : List.of("id", "code", "name", "displayName",
                "shortName", "displayShortName", "username")) {
            final JsonNode v = node.get(key);
            if (v != null && v.isTextual()) {
                hay.append(' ').append(v.asText().toLowerCase(Locale.ROOT));
            }
        }
        final String combined = hay.toString();
        for (final String tok : tokens) {
            if (!tok.isEmpty() && !combined.contains(tok)) {
                return false;
            }
        }
        return true;
    }

    private static boolean eqAny(final JsonNode node, final String lower, final String... fields) {
        for (final String f : fields) {
            final JsonNode v = node.get(f);
            if (v != null && v.isTextual() && v.asText().equalsIgnoreCase(lower)) {
                return true;
            }
        }
        return false;
    }

    private static List<JsonNode> extractValues(final JsonNode current,
                                                final String[] segments,
                                                final int idx) {
        if (current == null || current.isMissingNode() || current.isNull()) {
            return List.of();
        }
        if (idx >= segments.length) {
            return List.of(current);
        }
        final List<JsonNode> out = new ArrayList<>();
        if (current.isArray()) {
            for (final JsonNode elem : current) {
                out.addAll(extractValues(elem, segments, idx));
            }
            return out;
        }
        final String seg = segments[idx];
        final JsonNode child = current.get(seg);
        if (child == null) {
            // Fall back to `name` when `displayName` is absent (common in lightweight fixtures).
            if ("displayName".equals(seg) && current.has("name")) {
                return extractValues(current.get("name"), segments, idx + 1);
            }
            return List.of();
        }
        return extractValues(child, segments, idx + 1);
    }

    private static String firstText(final JsonNode node, final String field) {
        final List<JsonNode> vals = extractValues(node, field.split("\\."), 0);
        if (vals.isEmpty()) {
            return null;
        }
        final JsonNode first = vals.get(0);
        return first == null || first.isNull() ? null : first.asText();
    }
}
