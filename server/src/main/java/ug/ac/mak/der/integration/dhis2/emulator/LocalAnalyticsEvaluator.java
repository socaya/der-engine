package ug.ac.mak.der.integration.dhis2.emulator;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.IsoFields;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;

import ug.ac.mak.der.analytics.engine.EnrollmentExpressionContext;
import ug.ac.mak.der.analytics.engine.EventExpressionContext;
import ug.ac.mak.der.analytics.expression.Evaluator;
import ug.ac.mak.der.analytics.expression.Expression;
import ug.ac.mak.der.analytics.expression.ExpressionContext;
import ug.ac.mak.der.analytics.expression.Parser;

/**
 * Local edge analytics evaluator backing {@link AnalyticsQueryController} for
 * three DHIS2 aggregate analytics capabilities that execute 100% against DER
 * Server's local PostgreSQL database:
 *
 * <ol>
 *   <li><b>On-the-fly Indicator evaluation + {@code includeNumDen}</b>:
 *       evaluates mirrored DHIS2 indicator {@code numerator}/{@code denominator}
 *       expressions ({@code #{deUid}}, {@code #{deUid.cocUid}}, {@code C{constUid}})
 *       and {@code indicatorType.factor} directly over {@code der.aggregate_data_value}.</li>
 *   <li><b>Program Data Elements &amp; Attributes ({@code programUid.itemUid})</b>:
 *       aggregates local {@code der.edge_tracker_event}, {@code der.event}/{@code der.event_data_value},
 *       and {@code der.edge_enrollment}/{@code der.tracked_entity} records into standard
 *       {@code /api/analytics} rows.</li>
 *   <li><b>Custom Category &amp; Group-Set Dimensions</b>:
 *       resolves {@code CATEGORY}, {@code CATEGORY_OPTION_GROUP_SET},
 *       {@code DATA_ELEMENT_GROUP_SET}, and {@code ORGANISATION_UNIT_GROUP_SET}
 *       dimensions into local member UIDs for SQL filtering, axis grouping, and
 *       {@code metaData.items} hydration.</li>
 * </ol>
 */
final class LocalAnalyticsEvaluator {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Set<String> STANDARD_DIMS = Set.of("dx", "pe", "ou", "co", "ao");
    private static final Pattern DE_REF_PATTERN =
            Pattern.compile("#\\{([A-Za-z][A-Za-z0-9]{10})(?:\\.([A-Za-z0-9*]{1,11}))?(?:\\.[A-Za-z0-9*]{1,11})?\\}");

    private final JdbcTemplate jdbc;

    LocalAnalyticsEvaluator(final JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    // =========================================================================
    // 1. Custom Category & Group-Set Dimensions
    // =========================================================================

    record ResolvedCustomDimension(
            String dimUid,
            String dimName,
            String dimensionType,
            String itemDimensionType,
            String targetColumn,
            List<String> itemIds,
            Map<String, String> itemNames,
            Map<String, Set<String>> itemToMembers,
            Map<String, Set<String>> memberToItems,
            Set<String> allMembers) {

        boolean hasNoMatchingMembers() {
            return !itemIds.isEmpty() && allMembers.isEmpty();
        }
    }

    /** Resolves every non-standard dimension UID appearing in {@code dims} or {@code flt}. */
    Map<String, ResolvedCustomDimension> resolveCustomDimensions(
            final Map<String, List<String>> dims,
            final Map<String, List<String>> flt) {
        final Set<String> customUids = new LinkedHashSet<>();
        for (final String k : dims.keySet()) {
            if (!STANDARD_DIMS.contains(k)) {
                customUids.add(k);
            }
        }
        for (final String k : flt.keySet()) {
            if (!STANDARD_DIMS.contains(k)) {
                customUids.add(k);
            }
        }
        if (customUids.isEmpty()) {
            return Map.of();
        }

        final Map<String, ResolvedCustomDimension> out = new LinkedHashMap<>();
        final Map<String, Set<String>> coToCocs = loadCategoryOptionToCocMap();
        for (final String dimUid : customUids) {
            final List<String> requestedItems = unionDistinct(dims.get(dimUid), flt.get(dimUid));
            final ResolvedCustomDimension resolved = resolveSingleCustomDimension(
                    dimUid, requestedItems, coToCocs);
            if (resolved != null) {
                out.put(dimUid, resolved);
                // If the caller requested the custom dimension with no explicit items
                // (e.g. dimension=<catUid>), backfill the expanded items so metaData.dimensions
                // and Data Visualizer headers see all items of that dimension.
                if (dims.containsKey(dimUid) && dims.get(dimUid).isEmpty() && !resolved.itemIds().isEmpty()) {
                    dims.put(dimUid, new ArrayList<>(resolved.itemIds()));
                }
                if (flt.containsKey(dimUid) && flt.get(dimUid).isEmpty() && !resolved.itemIds().isEmpty()) {
                    flt.put(dimUid, new ArrayList<>(resolved.itemIds()));
                }
            }
        }
        return out;
    }

    private ResolvedCustomDimension resolveSingleCustomDimension(
            final String dimUid,
            final List<String> requestedItems,
            final Map<String, Set<String>> coToCocs) {
        try {
            final List<Map<String, Object>> found = jdbc.queryForList(
                    "SELECT resource, display_name, payload::text AS payload "
                            + "FROM der.metadata_catalog_item "
                            + "WHERE dhis2_uid = ? AND resource IN ("
                            + "'categories', 'categoryOptionGroupSets', "
                            + "'dataElementGroupSets', 'organisationUnitGroupSets') LIMIT 1",
                    dimUid);
            if (found.isEmpty()) {
                return null;
            }
            final String resource = String.valueOf(found.get(0).get("resource"));
            final String dimName = String.valueOf(found.get(0).get("display_name"));
            final JsonNode payload = parseJson(String.valueOf(found.get(0).get("payload")));
            return switch (resource) {
                case "categories" -> resolveCategoryDimension(dimUid, dimName, payload, requestedItems, coToCocs);
                case "categoryOptionGroupSets" -> resolveCategoryOptionGroupSet(
                        dimUid, dimName, payload, requestedItems, coToCocs);
                case "dataElementGroupSets" -> resolveGroupSet(
                        dimUid, dimName, "DATA_ELEMENT_GROUP_SET", "DATA_ELEMENT_GROUP",
                        "data_element_uid", "dataElementGroups", "dataElements", payload, requestedItems);
                case "organisationUnitGroupSets" -> resolveOrgUnitGroupSet(
                        dimUid, dimName, payload, requestedItems);
                default -> null;
            };
        } catch (final RuntimeException ignored) {
            return null;
        }
    }

    private ResolvedCustomDimension resolveCategoryDimension(
            final String dimUid,
            final String dimName,
            final JsonNode catPayload,
            final List<String> requestedItems,
            final Map<String, Set<String>> coToCocs) {
        final List<String> itemIds = requestedItems.isEmpty()
                ? extractRefIds(catPayload.get("categoryOptions"))
                : new ArrayList<>(requestedItems);
        final Map<String, String> itemNames = lookupCatalogNames("categoryOptions", itemIds);
        final Map<String, Set<String>> itemToMembers = new LinkedHashMap<>();
        final Map<String, Set<String>> memberToItems = new LinkedHashMap<>();
        final Set<String> allMembers = new LinkedHashSet<>();
        for (final String coUid : itemIds) {
            final Set<String> cocs = coToCocs.getOrDefault(coUid, Set.of());
            itemToMembers.put(coUid, cocs);
            allMembers.addAll(cocs);
            for (final String coc : cocs) {
                memberToItems.computeIfAbsent(coc, k -> new LinkedHashSet<>()).add(coUid);
            }
        }
        return new ResolvedCustomDimension(
                dimUid, dimName, "CATEGORY", "CATEGORY_OPTION", "category_option_combo_uid",
                itemIds, itemNames, itemToMembers, memberToItems, allMembers);
    }

    private ResolvedCustomDimension resolveCategoryOptionGroupSet(
            final String dimUid,
            final String dimName,
            final JsonNode cogsPayload,
            final List<String> requestedItems,
            final Map<String, Set<String>> coToCocs) {
        final List<String> groupIds = requestedItems.isEmpty()
                ? extractRefIds(cogsPayload.get("categoryOptionGroups"))
                : new ArrayList<>(requestedItems);
        final Map<String, JsonNode> groups = loadCatalogPayloads("categoryOptionGroups", groupIds);
        final Map<String, String> itemNames = new LinkedHashMap<>();
        final Map<String, Set<String>> itemToMembers = new LinkedHashMap<>();
        final Map<String, Set<String>> memberToItems = new LinkedHashMap<>();
        final Set<String> allMembers = new LinkedHashSet<>();
        for (final String gid : groupIds) {
            final JsonNode g = groups.get(gid);
            itemNames.put(gid, g == null ? gid : g.path("displayName").asText(g.path("name").asText(gid)));
            final Set<String> cocs = new LinkedHashSet<>();
            if (g != null) {
                for (final String coUid : extractRefIds(g.get("categoryOptions"))) {
                    cocs.addAll(coToCocs.getOrDefault(coUid, Set.of()));
                }
            }
            itemToMembers.put(gid, cocs);
            allMembers.addAll(cocs);
            for (final String coc : cocs) {
                memberToItems.computeIfAbsent(coc, k -> new LinkedHashSet<>()).add(gid);
            }
        }
        return new ResolvedCustomDimension(
                dimUid, dimName, "CATEGORY_OPTION_GROUP_SET", "CATEGORY_OPTION_GROUP",
                "category_option_combo_uid",
                groupIds, itemNames, itemToMembers, memberToItems, allMembers);
    }

    private ResolvedCustomDimension resolveGroupSet(
            final String dimUid,
            final String dimName,
            final String dimType,
            final String itemType,
            final String targetColumn,
            final String groupResource,
            final String memberField,
            final JsonNode gsPayload,
            final List<String> requestedItems) {
        final List<String> groupIds = requestedItems.isEmpty()
                ? extractRefIds(gsPayload.get(groupResource))
                : new ArrayList<>(requestedItems);
        final Map<String, JsonNode> groups = loadCatalogPayloads(groupResource, groupIds);
        final Map<String, String> itemNames = new LinkedHashMap<>();
        final Map<String, Set<String>> itemToMembers = new LinkedHashMap<>();
        final Map<String, Set<String>> memberToItems = new LinkedHashMap<>();
        final Set<String> allMembers = new LinkedHashSet<>();
        for (final String gid : groupIds) {
            final JsonNode g = groups.get(gid);
            itemNames.put(gid, g == null ? gid : g.path("displayName").asText(g.path("name").asText(gid)));
            final Set<String> members = new LinkedHashSet<>();
            if (g != null) {
                members.addAll(extractRefIds(g.get(memberField)));
            }
            itemToMembers.put(gid, members);
            allMembers.addAll(members);
            for (final String m : members) {
                memberToItems.computeIfAbsent(m, k -> new LinkedHashSet<>()).add(gid);
            }
        }
        return new ResolvedCustomDimension(
                dimUid, dimName, dimType, itemType, targetColumn,
                groupIds, itemNames, itemToMembers, memberToItems, allMembers);
    }

    private ResolvedCustomDimension resolveOrgUnitGroupSet(
            final String dimUid,
            final String dimName,
            final JsonNode gsPayload,
            final List<String> requestedItems) {
        final ResolvedCustomDimension base = resolveGroupSet(
                dimUid, dimName, "ORGANISATION_UNIT_GROUP_SET", "ORGANISATION_UNIT_GROUP",
                "org_unit_uid", "organisationUnitGroups", "organisationUnits", gsPayload, requestedItems);
        // Also merge reverse memberships stored on der.metadata_organisation_unit.payload->'organisationUnitGroups'
        final Map<String, Set<String>> itemToMembers = new LinkedHashMap<>();
        final Map<String, Set<String>> memberToItems = new LinkedHashMap<>();
        final Set<String> allMembers = new LinkedHashSet<>(base.allMembers());
        base.itemToMembers().forEach((k, v) -> itemToMembers.put(k, new LinkedHashSet<>(v)));
        base.memberToItems().forEach((k, v) -> memberToItems.put(k, new LinkedHashSet<>(v)));
        try {
            jdbc.query(
                    "SELECT dhis2_uid, (payload->'organisationUnitGroups')::text AS grps "
                            + "FROM der.metadata_organisation_unit "
                            + "WHERE payload ? 'organisationUnitGroups'",
                    rs -> {
                        final String ouUid = rs.getString("dhis2_uid");
                        final JsonNode arr = parseJson(rs.getString("grps"));
                        for (final String gid : extractRefIds(arr)) {
                            if (itemToMembers.containsKey(gid)) {
                                itemToMembers.get(gid).add(ouUid);
                                memberToItems.computeIfAbsent(ouUid, k -> new LinkedHashSet<>()).add(gid);
                                allMembers.add(ouUid);
                            }
                        }
                    });
        } catch (final RuntimeException ignored) {
            // mock-safe
        }
        return new ResolvedCustomDimension(
                base.dimUid(), base.dimName(), base.dimensionType(), base.itemDimensionType(),
                base.targetColumn(), base.itemIds(), base.itemNames(),
                itemToMembers, memberToItems, allMembers);
    }

    private Map<String, Set<String>> loadCategoryOptionToCocMap() {
        final Map<String, Set<String>> map = new LinkedHashMap<>();
        try {
            jdbc.query(
                    "SELECT dhis2_uid, payload::text AS payload FROM der.metadata_category_option_combo",
                    rs -> {
                        final String cocUid = rs.getString("dhis2_uid");
                        final JsonNode payload = parseJson(rs.getString("payload"));
                        for (final String coUid : extractRefIds(payload.get("categoryOptions"))) {
                            map.computeIfAbsent(coUid, k -> new LinkedHashSet<>()).add(cocUid);
                        }
                    });
        } catch (final RuntimeException ignored) {
            // mock-safe
        }
        return map;
    }

    /**
     * Re-aggregates raw SQL rows (which carry member columns like
     * {@code _custom_coc}, {@code _custom_de}, {@code _custom_ou}) into final
     * output rows keyed by {@code axes}, expanding each member UID to its
     * matching custom dimension item UID(s).
     */
    static List<List<Object>> aggregateWithCustomAxes(
            final List<Map<String, Object>> rawRows,
            final List<String> axes,
            final Map<String, ResolvedCustomDimension> customDims,
            final String agg,
            final boolean includeNumDen) {
        final Map<List<String>, AggAccumulator> buckets = new LinkedHashMap<>();
        for (final Map<String, Object> r : rawRows) {
            final Object vObj = r.get("value");
            if (!(vObj instanceof Number num)) {
                continue;
            }
            final double val = num.doubleValue();
            final long cnt = r.get("cnt") instanceof Number c ? c.longValue() : 1L;

            List<List<String>> keys = List.of(new ArrayList<>());
            for (final String ax : axes) {
                final ResolvedCustomDimension cd = customDims.get(ax);
                final List<String> candidates;
                if (cd != null) {
                    final String colAlias = customColumnAlias(cd.targetColumn());
                    final Object memberObj = r.get(colAlias);
                    if (memberObj == null) {
                        candidates = List.of();
                    } else {
                        final Set<String> items = cd.memberToItems().get(memberObj.toString());
                        candidates = items == null ? List.of() : new ArrayList<>(items);
                    }
                } else {
                    final Object stdObj = r.get(ax);
                    candidates = stdObj == null ? List.of() : List.of(stdObj.toString());
                }
                if (candidates.isEmpty()) {
                    keys = List.of();
                    break;
                }
                final List<List<String>> next = new ArrayList<>(keys.size() * candidates.size());
                for (final List<String> prefix : keys) {
                    for (final String c : candidates) {
                        final List<String> copy = new ArrayList<>(prefix.size() + 1);
                        copy.addAll(prefix);
                        copy.add(c);
                        next.add(copy);
                    }
                }
                keys = next;
            }
            for (final List<String> key : keys) {
                buckets.computeIfAbsent(key, k -> new AggAccumulator()).add(val, cnt);
            }
        }
        final List<List<Object>> out = new ArrayList<>(buckets.size());
        for (final Map.Entry<List<String>, AggAccumulator> e : buckets.entrySet()) {
            final List<Object> row = new ArrayList<>(axes.size() + (includeNumDen ? 6 : 1));
            row.addAll(e.getKey());
            row.add(formatDouble(e.getValue().result(agg)));
            if (includeNumDen) {
                appendEmptyNumDen(row);
            }
            out.add(row);
        }
        return out;
    }

    static String customColumnAlias(final String targetColumn) {
        return switch (targetColumn) {
            case "category_option_combo_uid" -> "_c_coc";
            case "data_element_uid" -> "_c_de";
            case "org_unit_uid" -> "_c_ou";
            default -> "_c_other";
        };
    }

    // =========================================================================
    // 2. Live Local Indicator Formula Evaluation (+ includeNumDen)
    // =========================================================================

    record IndicatorSpec(
            String uid,
            String numeratorExpr,
            String denominatorExpr,
            double factor,
            Integer decimals,
            Set<String> refDataElements) { }

    /**
     * Evaluates mirrored DHIS2 indicators directly against local
     * {@code der.aggregate_data_value} for any requested indicator UIDs not
     * already satisfied by pre-materialized {@code der.analytics_cell} rows
     * (or all indicators when {@code includeNumDen=true} so numerator,
     * denominator, and factor columns are populated).
     */
    void appendEvaluatedIndicatorRows(
            final List<List<Object>> rows,
            final List<String> axes,
            final List<String> plainDx,
            final Set<String> alreadyMaterializedDx,
            final List<String> periods,
            final List<String> orgUnits,
            final List<String> cocs,
            final Map<String, ResolvedCustomDimension> customDims,
            final boolean includeNumDen) {
        if (plainDx.isEmpty() || axes.contains("co")) {
            return;
        }
        final List<String> candidateUids = new ArrayList<>();
        for (final String uid : plainDx) {
            if (includeNumDen || !alreadyMaterializedDx.contains(uid)) {
                candidateUids.add(uid);
            }
        }
        if (candidateUids.isEmpty()) {
            return;
        }

        final Map<String, IndicatorSpec> specs = loadIndicatorSpecs(candidateUids);
        if (specs.isEmpty()) {
            return;
        }

        final Set<String> allRefDes = new LinkedHashSet<>();
        for (final IndicatorSpec spec : specs.values()) {
            allRefDes.addAll(spec.refDataElements());
        }
        if (allRefDes.isEmpty()) {
            return;
        }

        final Map<String, Double> constants = loadConstants();

        // Group local aggregate values by (non-dx output axes) -> (de / de.coc -> sum)
        final boolean hasPeAxis = axes.contains("pe");
        final boolean hasOuAxis = axes.contains("ou");
        final List<ResolvedCustomDimension> customAxes = new ArrayList<>();
        for (final String ax : axes) {
            if (customDims.containsKey(ax)) {
                customAxes.add(customDims.get(ax));
            }
        }
        final boolean hasCustomOuAxis = customAxes.stream()
                .anyMatch(c -> "org_unit_uid".equals(c.targetColumn()));
        final boolean hasCustomCocAxis = customAxes.stream()
                .anyMatch(c -> "category_option_combo_uid".equals(c.targetColumn()));

        final List<Object> params = new ArrayList<>();
        final StringBuilder where = new StringBuilder();
        appendInClause(where, params, "data_element_uid", new ArrayList<>(allRefDes));
        appendInClause(where, params, "period_iso", periods);
        appendInClause(where, params, "org_unit_uid", orgUnits);
        appendInClause(where, params, "category_option_combo_uid", cocs);
        for (final ResolvedCustomDimension cd : customDims.values()) {
            if (cd.hasNoMatchingMembers()) {
                return;
            }
            if (!"data_element_uid".equals(cd.targetColumn()) && !cd.allMembers().isEmpty()) {
                appendInClause(where, params, cd.targetColumn(), new ArrayList<>(cd.allMembers()));
            }
        }

        final StringBuilder select = new StringBuilder(
                "data_element_uid AS de, COALESCE(category_option_combo_uid, '') AS coc");
        final StringBuilder groupBy = new StringBuilder("data_element_uid, COALESCE(category_option_combo_uid, '')");
        if (hasPeAxis) {
            select.append(", period_iso AS pe");
            groupBy.append(", period_iso");
        }
        if (hasOuAxis || hasCustomOuAxis) {
            select.append(", org_unit_uid AS ou");
            groupBy.append(", org_unit_uid");
        }
        final String sql = "SELECT " + select
                + ", sum(value_text::double precision) AS val "
                + "FROM der.aggregate_data_value "
                + "WHERE " + where
                + "  AND value_text ~ '^-?[0-9]+(\\.[0-9]+)?$' "
                + "GROUP BY " + groupBy;

        final List<Map<String, Object>> raw;
        try {
            raw = jdbc.queryForList(sql, params.toArray());
        } catch (final RuntimeException ex) {
            return;
        }
        if (raw.isEmpty()) {
            return;
        }

        // Build per-slice map: sliceKey (non-dx axis values in order) -> operandValues
        final List<String> nonDxAxes = axes.stream().filter(a -> !"dx".equals(a)).toList();
        final Map<List<String>, Map<String, Double>> sliceData = new LinkedHashMap<>();
        for (final Map<String, Object> r : raw) {
            final String de = String.valueOf(r.get("de"));
            final String coc = r.get("coc") == null ? "" : String.valueOf(r.get("coc"));
            final double val = r.get("val") instanceof Number n ? n.doubleValue() : 0.0;

            List<List<String>> sliceKeys = List.of(new ArrayList<>());
            for (final String ax : nonDxAxes) {
                final List<String> candidates;
                if ("pe".equals(ax)) {
                    candidates = List.of(String.valueOf(r.get("pe")));
                } else if ("ou".equals(ax)) {
                    candidates = List.of(String.valueOf(r.get("ou")));
                } else if (customDims.containsKey(ax)) {
                    final ResolvedCustomDimension cd = customDims.get(ax);
                    final String member = switch (cd.targetColumn()) {
                        case "org_unit_uid" -> String.valueOf(r.get("ou"));
                        case "category_option_combo_uid" -> coc;
                        case "data_element_uid" -> de;
                        default -> "";
                    };
                    final Set<String> items = cd.memberToItems().get(member);
                    candidates = items == null ? List.of() : new ArrayList<>(items);
                } else {
                    candidates = List.of("");
                }
                if (candidates.isEmpty()) {
                    sliceKeys = List.of();
                    break;
                }
                final List<List<String>> next = new ArrayList<>();
                for (final List<String> prefix : sliceKeys) {
                    for (final String c : candidates) {
                        final List<String> copy = new ArrayList<>(prefix.size() + 1);
                        copy.addAll(prefix);
                        copy.add(c);
                        next.add(copy);
                    }
                }
                sliceKeys = next;
            }
            for (final List<String> sk : sliceKeys) {
                final Map<String, Double> vals = sliceData.computeIfAbsent(sk, k -> new LinkedHashMap<>());
                vals.merge(de, val, Double::sum);
                if (!coc.isEmpty()) {
                    vals.merge(de + "." + coc, val, Double::sum);
                }
                if (hasCustomCocAxis && !coc.isEmpty()) {
                    vals.merge(de + ".*", val, Double::sum);
                }
            }
        }

        // Remove any previously emitted analytics_cell rows for indicators we're
        // re-evaluating with includeNumDen so we don't duplicate them.
        if (includeNumDen) {
            final int dxIdx = axes.indexOf("dx");
            if (dxIdx >= 0) {
                rows.removeIf(row -> row.size() > dxIdx && specs.containsKey(String.valueOf(row.get(dxIdx))));
            }
        }

        for (final IndicatorSpec spec : specs.values()) {
            for (final Map.Entry<List<String>, Map<String, Double>> slice : sliceData.entrySet()) {
                final Map<String, Double> vals = slice.getValue();
                boolean hasAnyOperand = false;
                for (final String refDe : spec.refDataElements()) {
                    if (vals.containsKey(refDe)) {
                        hasAnyOperand = true;
                        break;
                    }
                }
                if (!hasAnyOperand) {
                    continue;
                }
                final Double num = evaluateIndicatorExpression(spec.numeratorExpr(), vals, constants);
                final Double den = evaluateIndicatorExpression(spec.denominatorExpr(), vals, constants);
                if (num == null || den == null || den == 0.0) {
                    continue;
                }
                final double rawVal = (num * spec.factor()) / den;
                final double rounded = roundIndicatorValue(rawVal, spec.decimals());

                final List<Object> row = new ArrayList<>(axes.size() + (includeNumDen ? 6 : 1));
                int nonDxIdx = 0;
                for (final String ax : axes) {
                    if ("dx".equals(ax)) {
                        row.add(spec.uid());
                    } else {
                        row.add(slice.getKey().get(nonDxIdx++));
                    }
                }
                row.add(formatDouble(rounded));
                if (includeNumDen) {
                    row.add(formatDouble(num));
                    row.add(formatDouble(den));
                    row.add(formatDouble(spec.factor()));
                    row.add(formatDouble(spec.factor()));
                    row.add("1");
                }
                rows.add(row);
            }
        }
    }

    static Double evaluateIndicatorExpression(final String rawExpr,
                                              final Map<String, Double> values,
                                              final Map<String, Double> constants) {
        if (rawExpr == null || rawExpr.isBlank()) {
            return null;
        }
        // Normalize 3-part refs #{de.coc.aoc} -> #{de.coc} and #{de.*} -> #{de}
        final String normalized = normalizeIndicatorExpression(rawExpr);
        try {
            final Expression ast = Parser.parse(normalized);
            final ExpressionContext ctx = new ExpressionContext() {
                @Override
                public Optional<Object> dataElement(final String first, final String second) {
                    if (first == null) {
                        return Optional.of(BigDecimal.valueOf(values.getOrDefault(second, 0.0)));
                    }
                    final String key = first + "." + second;
                    return Optional.of(BigDecimal.valueOf(values.getOrDefault(key, 0.0)));
                }

                @Override
                public Optional<Object> attribute(final String uid) {
                    return Optional.of(BigDecimal.ZERO);
                }

                @Override
                public Optional<Object> variable(final String name) {
                    return Optional.of(BigDecimal.ZERO);
                }

                @Override
                public Optional<Object> constant(final String uid) {
                    return Optional.of(BigDecimal.valueOf(constants.getOrDefault(uid, 0.0)));
                }
            };
            final Object result = new Evaluator(ctx).eval(ast);
            if (result instanceof BigDecimal bd) {
                return bd.doubleValue();
            }
            if (result instanceof Number n) {
                return n.doubleValue();
            }
            return null;
        } catch (final RuntimeException ex) {
            return null;
        }
    }

    private static String normalizeIndicatorExpression(final String expr) {
        final Matcher m = DE_REF_PATTERN.matcher(expr);
        final StringBuffer sb = new StringBuffer();
        while (m.find()) {
            final String de = m.group(1);
            final String coc = m.group(2);
            final String replacement = (coc == null || "*".equals(coc))
                    ? "#{" + de + "}"
                    : "#{" + de + "." + coc + "}";
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static double roundIndicatorValue(final double value, final Integer decimals) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            return value;
        }
        final int scale = decimals != null && decimals >= 0 ? decimals : 2;
        return BigDecimal.valueOf(value).setScale(scale, RoundingMode.HALF_UP).doubleValue();
    }

    private Map<String, IndicatorSpec> loadIndicatorSpecs(final List<String> uids) {
        final Map<String, IndicatorSpec> out = new LinkedHashMap<>();
        if (uids.isEmpty()) {
            return out;
        }
        final Map<String, Double> typeFactors = loadIndicatorTypeFactors();
        try {
            final List<Map<String, Object>> found = jdbc.queryForList(
                    "SELECT dhis2_uid, payload::text AS payload "
                            + "FROM der.metadata_catalog_item "
                            + "WHERE resource = 'indicators' AND dhis2_uid IN ("
                            + placeholders(uids.size()) + ")",
                    uids.toArray());
            for (final Map<String, Object> r : found) {
                final String uid = String.valueOf(r.get("dhis2_uid"));
                final JsonNode p = parseJson(String.valueOf(r.get("payload")));
                final String num = p.path("numerator").asText("");
                final String den = p.path("denominator").asText("1");
                if (num.isBlank()) {
                    continue;
                }
                double factor = 1.0;
                final JsonNode indType = p.get("indicatorType");
                if (indType != null) {
                    if (indType.has("factor") && indType.get("factor").isNumber()) {
                        factor = indType.get("factor").asDouble(1.0);
                    } else {
                        final String typeId = indType.path("id").asText("");
                        if (!typeId.isEmpty() && typeFactors.containsKey(typeId)) {
                            factor = typeFactors.get(typeId);
                        }
                    }
                }
                final Integer decimals = p.has("decimals") && p.get("decimals").isInt()
                        ? p.get("decimals").asInt() : null;
                final Set<String> refs = new LinkedHashSet<>();
                extractReferencedDataElements(num, refs);
                extractReferencedDataElements(den, refs);
                out.put(uid, new IndicatorSpec(uid, num, den, factor, decimals, refs));
            }
        } catch (final RuntimeException ignored) {
            // mock-safe
        }
        return out;
    }

    private static void extractReferencedDataElements(final String expr, final Set<String> out) {
        if (expr == null) {
            return;
        }
        final Matcher m = DE_REF_PATTERN.matcher(expr);
        while (m.find()) {
            out.add(m.group(1));
        }
    }

    private Map<String, Double> loadIndicatorTypeFactors() {
        final Map<String, Double> map = new LinkedHashMap<>();
        try {
            jdbc.query(
                    "SELECT dhis2_uid, payload->>'factor' AS factor "
                            + "FROM der.metadata_catalog_item WHERE resource = 'indicatorTypes'",
                    rs -> {
                        final String f = rs.getString("factor");
                        if (f != null && !f.isBlank()) {
                            try {
                                map.put(rs.getString("dhis2_uid"), Double.parseDouble(f));
                            } catch (final NumberFormatException ignored) { }
                        }
                    });
        } catch (final RuntimeException ignored) {
            // mock-safe
        }
        return map;
    }

    private Map<String, Double> loadConstants() {
        final Map<String, Double> map = new LinkedHashMap<>();
        try {
            jdbc.query(
                    "SELECT dhis2_uid, payload->>'value' AS val "
                            + "FROM der.metadata_catalog_item WHERE resource = 'constants'",
                    rs -> {
                        final String v = rs.getString("val");
                        if (v != null && !v.isBlank()) {
                            try {
                                map.put(rs.getString("dhis2_uid"), Double.parseDouble(v));
                            } catch (final NumberFormatException ignored) { }
                        }
                    });
        } catch (final RuntimeException ignored) {
            // mock-safe
        }
        return map;
    }

    // =========================================================================
    // 3. Program Data Elements & Attributes (programUid.itemUid) in /api/analytics
    // =========================================================================

    /** Returns the subset of {@code candidateUids} that exist in {@code der.metadata_program}. */
    Set<String> findMirroredProgramUids(final Set<String> candidateUids) {
        if (candidateUids.isEmpty()) {
            return Set.of();
        }
        final List<String> list = new ArrayList<>(candidateUids);
        final Set<String> found = new LinkedHashSet<>();
        try {
            found.addAll(jdbc.queryForList(
                    "SELECT dhis2_uid FROM der.metadata_program WHERE dhis2_uid IN ("
                            + placeholders(list.size()) + ")",
                    String.class, list.toArray()));
        } catch (final RuntimeException ignored) {
            // mock-safe
        }
        return found;
    }

    /**
     * Aggregates local tracker/event data items ({@code programUid.deUid} and
     * {@code programUid.teaUid}) into {@code /api/analytics} rows.
     */
    void appendProgramDataItemRows(
            final List<List<Object>> rows,
            final List<String> axes,
            final List<String[]> programDataSpecs,
            final List<String> periods,
            final List<String> orgUnits,
            final Map<String, ResolvedCustomDimension> customDims,
            final String agg,
            final boolean includeNumDen) {
        if (programDataSpecs.isEmpty() || axes.contains("co")) {
            return;
        }
        final List<String> safePeriods = periods == null ? List.of() : periods;
        final List<String> effectiveOus = intersectWithCustomOuFilters(orgUnits, customDims);
        if (effectiveOus != null && effectiveOus.isEmpty()) {
            return;
        }

        final Set<String> teaUids = findMirroredTeaUids(
                programDataSpecs.stream().map(s -> s[1]).toList());
        final LocalDate[] dateBounds = computeDateBounds(safePeriods);

        for (final String[] spec : programDataSpecs) {
            final String progUid = spec[0];
            final String itemUid = spec[1];
            final String dxToken = spec[2];
            final boolean isTea = teaUids.contains(itemUid);

            final List<LocalEventSample> samples = isTea
                    ? loadEnrollmentAttributeSamples(progUid, itemUid, effectiveOus, dateBounds)
                    : loadEventDataElementSamples(progUid, itemUid, effectiveOus, dateBounds);
            if (samples.isEmpty()) {
                continue;
            }

            final Map<List<String>, AggAccumulator> buckets = new LinkedHashMap<>();
            for (final LocalEventSample sample : samples) {
                final List<String> matchingPeriods = matchingPeriods(sample.isoDay(), safePeriods);
                if (matchingPeriods.isEmpty()) {
                    continue;
                }
                final Double numeric = parseEventNumeric(sample.rawValue(), agg);
                if (numeric == null) {
                    continue;
                }
                for (final String pe : matchingPeriods) {
                    List<List<String>> keys = List.of(new ArrayList<>());
                    for (final String ax : axes) {
                        final List<String> candidates;
                        if ("dx".equals(ax)) {
                            candidates = List.of(dxToken);
                        } else if ("pe".equals(ax)) {
                            candidates = List.of(pe);
                        } else if ("ou".equals(ax)) {
                            candidates = List.of(sample.orgUnitUid());
                        } else if (customDims.containsKey(ax)
                                && "org_unit_uid".equals(customDims.get(ax).targetColumn())) {
                            final Set<String> grps = customDims.get(ax).memberToItems().get(sample.orgUnitUid());
                            candidates = grps == null ? List.of() : new ArrayList<>(grps);
                        } else {
                            candidates = List.of("");
                        }
                        if (candidates.isEmpty()) {
                            keys = List.of();
                            break;
                        }
                        final List<List<String>> next = new ArrayList<>();
                        for (final List<String> prefix : keys) {
                            for (final String c : candidates) {
                                final List<String> copy = new ArrayList<>(prefix.size() + 1);
                                copy.addAll(prefix);
                                copy.add(c);
                                next.add(copy);
                            }
                        }
                        keys = next;
                    }
                    for (final List<String> key : keys) {
                        buckets.computeIfAbsent(key, k -> new AggAccumulator()).add(numeric, 1L);
                    }
                }
            }
            for (final Map.Entry<List<String>, AggAccumulator> e : buckets.entrySet()) {
                final List<Object> row = new ArrayList<>(axes.size() + (includeNumDen ? 6 : 1));
                row.addAll(e.getKey());
                row.add(formatDouble(e.getValue().result(agg)));
                if (includeNumDen) {
                    appendEmptyNumDen(row);
                }
                rows.add(row);
            }
        }
    }

    /** Resolves {@link AnalyticsQueryController.ItemMeta} for {@code programUid.itemUid} tokens. */
    Map<String, AnalyticsQueryController.ItemMeta> resolveProgramDataItemMeta(
            final List<String[]> programDataSpecs) {
        if (programDataSpecs.isEmpty()) {
            return Map.of();
        }
        final Set<String> progUids = new LinkedHashSet<>();
        final Set<String> itemUids = new LinkedHashSet<>();
        for (final String[] s : programDataSpecs) {
            progUids.add(s[0]);
            itemUids.add(s[1]);
        }
        final Map<String, String> progNames = lookupTableNames("der.metadata_program", progUids);
        final Map<String, String[]> deInfo = lookupDeOrTeaInfo("der.metadata_data_element", itemUids);
        final Map<String, String[]> teaInfo = lookupDeOrTeaInfo("der.metadata_tracked_entity_attribute", itemUids);

        final Map<String, AnalyticsQueryController.ItemMeta> out = new LinkedHashMap<>();
        for (final String[] s : programDataSpecs) {
            final String progUid = s[0];
            final String itemUid = s[1];
            final String token = s[2];
            final String progName = progNames.getOrDefault(progUid, progUid);
            final boolean isTea = !deInfo.containsKey(itemUid) && teaInfo.containsKey(itemUid);
            final String[] info = isTea ? teaInfo.get(itemUid) : deInfo.get(itemUid);
            final String itemName = info != null && info[0] != null ? info[0] : itemUid;
            final String valueType = info != null && info[1] != null ? info[1] : "NUMBER";
            final String aggType = info != null && info[2] != null ? info[2] : "SUM";
            out.put(token, new AnalyticsQueryController.ItemMeta(
                    token,
                    progName + " " + itemName,
                    null,
                    isTea ? "PROGRAM_ATTRIBUTE" : "PROGRAM_DATA_ELEMENT",
                    valueType,
                    aggType,
                    null, null, null));
        }
        return out;
    }

    private List<LocalEventSample> loadEventDataElementSamples(
            final String progUid,
            final String deUid,
            final List<String> orgUnits,
            final LocalDate[] dateBounds) {
        final Map<String, LocalEventSample> byEvent = new LinkedHashMap<>();
        // 1. Canonical tracker events (der.edge_tracker_event)
        try {
            final List<Object> params = new ArrayList<>();
            final StringBuilder sql = new StringBuilder(
                    "SELECT event_uid, org_unit_uid, occurred_date, data_values ->> ? AS val "
                            + "FROM der.edge_tracker_event WHERE program_uid = ? "
                            + "  AND data_values ? ?");
            params.add(deUid);
            params.add(progUid);
            params.add(deUid);
            appendInClause(sql, params, "org_unit_uid", orgUnits);
            appendDateRangeClause(sql, params, "occurred_date", dateBounds, false);
            jdbc.query(sql.toString(), rs -> {
                final String uid = rs.getString("event_uid");
                final var d = rs.getDate("occurred_date");
                final String val = rs.getString("val");
                if (d != null && val != null && !val.isBlank()) {
                    byEvent.put(uid, new LocalEventSample(
                            rs.getString("org_unit_uid"), d.toLocalDate().toString(), val));
                }
            }, params.toArray());
        } catch (final RuntimeException ignored) {
            // mock-safe
        }

        // 2. Event-program / legacy events (der.event + der.event_data_value)
        try {
            final List<Object> params = new ArrayList<>();
            final StringBuilder sql = new StringBuilder(
                    "SELECT e.event_id::text AS eid, e.org_unit_uid, e.occurred_at, v.value_text "
                            + "FROM der.event e "
                            + "JOIN der.event_data_value v ON v.event_id = e.event_id "
                            + "WHERE e.program_uid = ? AND v.data_element_uid = ?");
            params.add(progUid);
            params.add(deUid);
            appendInClause(sql, params, "e.org_unit_uid", orgUnits);
            appendDateRangeClause(sql, params, "e.occurred_at", dateBounds, true);
            final List<Map<String, Object>> evRows = jdbc.queryForList(sql.toString(), params.toArray());
            for (final Map<String, Object> r : evRows) {
                final String eid = String.valueOf(r.get("eid"));
                if (byEvent.containsKey(eid)) {
                    continue;
                }
                final Object tsObj = r.get("occurred_at");
                final String ts = tsObj == null ? "" : tsObj.toString();
                final String day = ts.length() >= 10 ? ts.substring(0, 10) : "";
                final String val = r.get("value_text") == null ? "" : r.get("value_text").toString();
                if (!day.isEmpty() && !val.isBlank()) {
                    byEvent.put(eid, new LocalEventSample(
                            String.valueOf(r.get("org_unit_uid")), day, val));
                }
            }
        } catch (final RuntimeException ignored) {
            // mock-safe
        }
        return new ArrayList<>(byEvent.values());
    }

    private List<LocalEventSample> loadEnrollmentAttributeSamples(
            final String progUid,
            final String teaUid,
            final List<String> orgUnits,
            final LocalDate[] dateBounds) {
        final List<LocalEventSample> out = new ArrayList<>();
        try {
            final List<Object> params = new ArrayList<>();
            final StringBuilder sql = new StringBuilder(
                    "SELECT e.org_unit_uid, e.enrollment_date, t.attributes ->> ? AS val "
                            + "FROM der.edge_enrollment e "
                            + "JOIN der.tracked_entity t ON t.tei_uid = e.tei_uid "
                            + "WHERE e.program_uid = ? AND t.attributes ? ?");
            params.add(teaUid);
            params.add(progUid);
            params.add(teaUid);
            appendInClause(sql, params, "e.org_unit_uid", orgUnits);
            appendDateRangeClause(sql, params, "e.enrollment_date", dateBounds, false);
            jdbc.query(sql.toString(), rs -> {
                final var d = rs.getDate("enrollment_date");
                final String val = rs.getString("val");
                if (d != null && val != null && !val.isBlank()) {
                    out.add(new LocalEventSample(
                            rs.getString("org_unit_uid"), d.toLocalDate().toString(), val));
                }
            }, params.toArray());
        } catch (final RuntimeException ignored) {
            // mock-safe
        }
        return out;
    }

    private Set<String> findMirroredTeaUids(final List<String> uids) {
        if (uids.isEmpty()) {
            return Set.of();
        }
        final List<String> distinct = new ArrayList<>(new LinkedHashSet<>(uids));
        final Set<String> out = new LinkedHashSet<>();
        try {
            out.addAll(jdbc.queryForList(
                    "SELECT dhis2_uid FROM der.metadata_tracked_entity_attribute WHERE dhis2_uid IN ("
                            + placeholders(distinct.size()) + ")",
                    String.class, distinct.toArray()));
        } catch (final RuntimeException ignored) {
            // mock-safe
        }
        return out;
    }

    private static List<String> intersectWithCustomOuFilters(
            final List<String> orgUnits,
            final Map<String, ResolvedCustomDimension> customDims) {
        Set<String> allowed = orgUnits == null ? null : new LinkedHashSet<>(orgUnits);
        for (final ResolvedCustomDimension cd : customDims.values()) {
            if (!"org_unit_uid".equals(cd.targetColumn())) {
                continue;
            }
            if (cd.hasNoMatchingMembers()) {
                return List.of();
            }
            if (!cd.allMembers().isEmpty()) {
                if (allowed == null) {
                    allowed = new LinkedHashSet<>(cd.allMembers());
                } else {
                    allowed.retainAll(cd.allMembers());
                }
            }
        }
        return allowed == null ? null : new ArrayList<>(allowed);
    }

    private static List<String> matchingPeriods(final String isoDay, final List<String> periods) {
        if (isoDay == null || isoDay.length() < 10) {
            return List.of();
        }
        final String y = isoDay.substring(0, 4);
        final String ym = y + isoDay.substring(5, 7);
        final String ymd = ym + isoDay.substring(8, 10);
        final int month = Integer.parseInt(isoDay.substring(5, 7));
        final String yq = y + "Q" + (((month - 1) / 3) + 1);
        final String ys = y + "S" + (month <= 6 ? 1 : 2);
        String yw1 = null;
        String yw2 = null;
        try {
            final LocalDate ld = LocalDate.parse(isoDay.substring(0, 10));
            final int wYear = ld.get(IsoFields.WEEK_BASED_YEAR);
            final int week = ld.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR);
            yw1 = wYear + "W" + week;
            yw2 = String.format("%04dW%02d", wYear, week);
        } catch (final RuntimeException ignored) { }
        if (periods.isEmpty()) {
            return List.of(ym);
        }
        final List<String> matched = new ArrayList<>();
        for (final String p : periods) {
            if (p.equals(y) || p.equals(ym) || p.equals(ymd) || p.equals(yq) || p.equals(ys)
                    || (yw1 != null && (p.equals(yw1) || p.equals(yw2)))) {
                matched.add(p);
            }
        }
        return matched;
    }

    /** Computes tight [minDate, maxDate] inclusive SQL filter bounds for a list of ISO periods. */
    static LocalDate[] computeDateBounds(final List<String> periods) {
        if (periods == null || periods.isEmpty()) {
            return null;
        }
        LocalDate min = null;
        LocalDate max = null;
        for (final String raw : periods) {
            final LocalDate[] span = periodSpan(raw);
            if (span == null) {
                return null; // unrecognized period token -> do not over-constrain SQL
            }
            if (min == null || span[0].isBefore(min)) {
                min = span[0];
            }
            if (max == null || span[1].isAfter(max)) {
                max = span[1];
            }
        }
        return min == null ? null : new LocalDate[] {min, max};
    }

    private static LocalDate[] periodSpan(final String p) {
        if (p == null || p.isBlank()) {
            return null;
        }
        final String s = p.trim();
        try {
            if (s.matches("\\d{4}")) {
                final int y = Integer.parseInt(s);
                return new LocalDate[] {LocalDate.of(y, 1, 1), LocalDate.of(y, 12, 31)};
            }
            if (s.matches("\\d{6}")) {
                final YearMonth ym = YearMonth.of(
                        Integer.parseInt(s.substring(0, 4)),
                        Integer.parseInt(s.substring(4, 6)));
                return new LocalDate[] {ym.atDay(1), ym.atEndOfMonth()};
            }
            if (s.matches("\\d{8}")) {
                final LocalDate d = LocalDate.of(
                        Integer.parseInt(s.substring(0, 4)),
                        Integer.parseInt(s.substring(4, 6)),
                        Integer.parseInt(s.substring(6, 8)));
                return new LocalDate[] {d, d};
            }
            if (s.matches("\\d{4}Q[1-4]")) {
                final int y = Integer.parseInt(s.substring(0, 4));
                final int q = s.charAt(5) - '0';
                final int startMonth = (q - 1) * 3 + 1;
                return new LocalDate[] {
                        LocalDate.of(y, startMonth, 1),
                        YearMonth.of(y, startMonth + 2).atEndOfMonth()
                };
            }
            if (s.matches("\\d{4}S[1-2]")) {
                final int y = Integer.parseInt(s.substring(0, 4));
                final int half = s.charAt(5) - '0';
                return half == 1
                        ? new LocalDate[] {LocalDate.of(y, 1, 1), LocalDate.of(y, 6, 30)}
                        : new LocalDate[] {LocalDate.of(y, 7, 1), LocalDate.of(y, 12, 31)};
            }
            if (s.matches("\\d{4}W\\d{1,2}")) {
                final int y = Integer.parseInt(s.substring(0, 4));
                final int w = Integer.parseInt(s.substring(5));
                final LocalDate monday = LocalDate.of(y, 1, 4)
                        .with(IsoFields.WEEK_OF_WEEK_BASED_YEAR, Math.max(1, Math.min(53, w)))
                        .with(java.time.DayOfWeek.MONDAY);
                return new LocalDate[] {monday, monday.plusDays(6)};
            }
        } catch (final RuntimeException ignored) { }
        return null;
    }

    static void appendDateRangeClause(final StringBuilder sql,
                                      final List<Object> params,
                                      final String col,
                                      final LocalDate[] bounds,
                                      final boolean isTimestamp) {
        if (bounds == null) {
            return;
        }
        if (isTimestamp) {
            sql.append(" AND ").append(col).append(" >= ? AND ").append(col).append(" < ?");
            params.add(java.sql.Timestamp.valueOf(bounds[0].atStartOfDay()));
            params.add(java.sql.Timestamp.valueOf(bounds[1].plusDays(1).atStartOfDay()));
        } else {
            sql.append(" AND ").append(col).append(" >= ? AND ").append(col).append(" <= ?");
            params.add(java.sql.Date.valueOf(bounds[0]));
            params.add(java.sql.Date.valueOf(bounds[1]));
        }
    }

    // =========================================================================
    // 4. Real-Time Local DHIS2 Program Indicator Evaluation (EVENT & ENROLLMENT)
    // =========================================================================

    private record ProgramIndicatorSpec(
            String uid,
            String programUid,
            String analyticsType,
            String aggregationType,
            String expression,
            String filter,
            Integer decimals,
            String dateAnchor,
            boolean distinctTei,
            boolean distinctEnrollment,
            boolean needsParentEnrollment) { }

    /**
     * Evaluates mirrored DHIS2 Program Indicators ({@code resource = 'programIndicators'})
     * directly against local edge tables for any requested PI UID not already satisfied
     * by {@code der.analytics_cell} — supporting EVENT &amp; ENROLLMENT analytics types,
     * single-event ({@code der.event}) &amp; tracker ({@code der.edge_tracker_event}),
     * {@code V{tei_count}}/{@code V{enrollment_count}} distinct counting,
     * {@code analyticsPeriodBoundaries}, and all period granularities &amp; custom axes.
     */
    void appendProgramIndicatorRows(
            final List<List<Object>> rows,
            final List<String> axes,
            final List<String> plainDx,
            final Set<String> alreadyMaterializedDx,
            final List<String> periods,
            final List<String> orgUnits,
            final Map<String, ResolvedCustomDimension> customDims,
            final boolean includeNumDen) {
        if (plainDx.isEmpty() || axes.contains("co")) {
            return;
        }
        final List<String> candidateUids = new ArrayList<>();
        for (final String uid : plainDx) {
            if (!alreadyMaterializedDx.contains(uid)) {
                candidateUids.add(uid);
            }
        }
        if (candidateUids.isEmpty()) {
            return;
        }
        final Map<String, ProgramIndicatorSpec> specs = loadProgramIndicatorSpecs(candidateUids);
        if (specs.isEmpty()) {
            return;
        }

        final List<String> safePeriods = periods == null ? List.of() : periods;
        final List<String> effectiveOus = intersectWithCustomOuFilters(orgUnits, customDims);
        if (effectiveOus != null && effectiveOus.isEmpty()) {
            return;
        }
        final LocalDate[] dateBounds = computeDateBounds(safePeriods);
        final Map<String, Object> constants = loadConstantsAsObjects();
        final Map<String, Set<String>> ouGroups = loadOrgUnitGroupMemberships();

        // Group PIs by (programUid, analyticsType) so we load each program's rows ONCE
        final Map<String, List<ProgramIndicatorSpec>> eventSpecsByProg = new LinkedHashMap<>();
        final Map<String, List<ProgramIndicatorSpec>> enrollSpecsByProg = new LinkedHashMap<>();
        for (final ProgramIndicatorSpec spec : specs.values()) {
            if ("ENROLLMENT".equalsIgnoreCase(spec.analyticsType())) {
                enrollSpecsByProg.computeIfAbsent(spec.programUid(), k -> new ArrayList<>()).add(spec);
            } else {
                eventSpecsByProg.computeIfAbsent(spec.programUid(), k -> new ArrayList<>()).add(spec);
            }
        }

        for (final Map.Entry<String, List<ProgramIndicatorSpec>> entry : eventSpecsByProg.entrySet()) {
            evaluateEventProgramIndicators(rows, axes, entry.getKey(), entry.getValue(),
                    safePeriods, effectiveOus, dateBounds, customDims, constants, ouGroups, includeNumDen);
        }
        for (final Map.Entry<String, List<ProgramIndicatorSpec>> entry : enrollSpecsByProg.entrySet()) {
            evaluateEnrollmentProgramIndicators(rows, axes, entry.getKey(), entry.getValue(),
                    safePeriods, effectiveOus, dateBounds, customDims, constants, ouGroups, includeNumDen);
        }
    }

    private void evaluateEventProgramIndicators(
            final List<List<Object>> rows,
            final List<String> axes,
            final String programUid,
            final List<ProgramIndicatorSpec> specs,
            final List<String> safePeriods,
            final List<String> effectiveOus,
            final LocalDate[] dateBounds,
            final Map<String, ResolvedCustomDimension> customDims,
            final Map<String, Object> constants,
            final Map<String, Set<String>> ouGroups,
            final boolean includeNumDen) {
        final boolean needParent = specs.stream().anyMatch(ProgramIndicatorSpec::needsParentEnrollment);
        final boolean allEventDate = specs.stream().allMatch(s -> "EVENT_DATE".equals(s.dateAnchor()));
        final List<LoadedPiEvent> events = loadPiEvents(
                programUid, effectiveOus, allEventDate ? dateBounds : null, needParent);
        if (events.isEmpty()) {
            return;
        }

        for (final ProgramIndicatorSpec spec : specs) {
            final Expression exprAst;
            final Expression filterAst;
            try {
                exprAst = Parser.parse(spec.expression());
                filterAst = (spec.filter() != null && !spec.filter().isBlank())
                        ? Parser.parse(spec.filter()) : null;
            } catch (final RuntimeException ex) {
                continue;
            }

            final Map<List<String>, PiAccumulator> buckets = new LinkedHashMap<>();
            for (final LoadedPiEvent ev : events) {
                if ("SKIPPED".equalsIgnoreCase(ev.status())) {
                    continue;
                }
                final LocalDate anchorDate = switch (spec.dateAnchor()) {
                    case "ENROLLMENT_DATE" -> ev.enrollmentDate() != null ? ev.enrollmentDate() : ev.occurredDate();
                    case "INCIDENT_DATE" -> ev.incidentDate() != null
                            ? ev.incidentDate()
                            : (ev.enrollmentDate() != null ? ev.enrollmentDate() : ev.occurredDate());
                    default -> ev.occurredDate();
                };
                if (anchorDate == null) {
                    continue;
                }
                final List<String> matchedPe = matchingPeriods(anchorDate.toString(), safePeriods);
                if (matchedPe.isEmpty()) {
                    continue;
                }
                final EventExpressionContext.EventEnrichment enrich = new EventExpressionContext.EventEnrichment(
                        programUid, ev.enrollmentUid(), ev.teiUid(),
                        ev.enrollmentDate(), ev.incidentDate(), null, null,
                        ev.attributes(), constants, ouGroups.getOrDefault(ev.orgUnitUid(), Set.of()));
                final ExpressionContext ctx = EventExpressionContext.of(
                        ev.stageUid(), ev.dataValues(), ev.occurredDate(),
                        ev.orgUnitUid(), ev.status(), enrich);
                try {
                    final Evaluator evaluator = new Evaluator(ctx);
                    if (filterAst != null && !isTruthyObject(evaluator.eval(filterAst))) {
                        continue;
                    }
                    final Object rawVal = evaluator.eval(exprAst);
                    final Double numeric = extractPiNumeric(rawVal, spec.aggregationType());
                    if (numeric == null) {
                        continue;
                    }
                    final String distinctKey = spec.distinctTei()
                            ? (ev.teiUid() != null ? ev.teiUid() : ev.eventUid())
                            : (spec.distinctEnrollment()
                                    ? (ev.enrollmentUid() != null ? ev.enrollmentUid() : ev.eventUid())
                                    : null);
                    accumulatePiKeys(buckets, axes, spec.uid(), matchedPe, ev.orgUnitUid(),
                            customDims, numeric, distinctKey);
                } catch (final RuntimeException ignored) { }
            }
            emitPiBucketRows(rows, axes, buckets, spec, includeNumDen);
        }
    }

    private void evaluateEnrollmentProgramIndicators(
            final List<List<Object>> rows,
            final List<String> axes,
            final String programUid,
            final List<ProgramIndicatorSpec> specs,
            final List<String> safePeriods,
            final List<String> effectiveOus,
            final LocalDate[] dateBounds,
            final Map<String, ResolvedCustomDimension> customDims,
            final Map<String, Object> constants,
            final Map<String, Set<String>> ouGroups,
            final boolean includeNumDen) {
        final boolean allEnrollDate = specs.stream().allMatch(s -> "ENROLLMENT_DATE".equals(s.dateAnchor()));
        final List<LoadedPiEnrollment> enrolls = loadPiEnrollments(
                programUid, effectiveOus, allEnrollDate ? dateBounds : null);
        if (enrolls.isEmpty()) {
            return;
        }
        final Map<String, List<EnrollmentExpressionContext.EventRow>> eventsByEnroll =
                loadEventsGroupedByEnrollment(enrolls.stream().map(LoadedPiEnrollment::enrollmentUid).toList());

        for (final ProgramIndicatorSpec spec : specs) {
            final Expression exprAst;
            final Expression filterAst;
            try {
                exprAst = Parser.parse(spec.expression());
                filterAst = (spec.filter() != null && !spec.filter().isBlank())
                        ? Parser.parse(spec.filter()) : null;
            } catch (final RuntimeException ex) {
                continue;
            }

            final Map<List<String>, PiAccumulator> buckets = new LinkedHashMap<>();
            for (final LoadedPiEnrollment en : enrolls) {
                if ("CANCELLED".equalsIgnoreCase(en.status())) {
                    continue;
                }
                final List<EnrollmentExpressionContext.EventRow> evRows =
                        eventsByEnroll.getOrDefault(en.enrollmentUid(), List.of());
                final LocalDate latestEvDate = evRows.isEmpty() ? null : evRows.get(0).occurredDate();
                final LocalDate anchorDate = switch (spec.dateAnchor()) {
                    case "INCIDENT_DATE" -> en.incidentDate() != null ? en.incidentDate() : en.enrollmentDate();
                    case "EVENT_DATE" -> latestEvDate != null ? latestEvDate : en.enrollmentDate();
                    default -> en.enrollmentDate();
                };
                if (anchorDate == null) {
                    continue;
                }
                final List<String> matchedPe = matchingPeriods(anchorDate.toString(), safePeriods);
                if (matchedPe.isEmpty()) {
                    continue;
                }
                final EnrollmentExpressionContext.Enrollment model =
                        new EnrollmentExpressionContext.Enrollment(
                                en.enrollmentUid(), programUid, en.teiUid(), en.orgUnitUid(),
                                en.enrollmentDate(), en.incidentDate(), en.status());
                final ExpressionContext ctx = EnrollmentExpressionContext.of(
                        MAPPER, model, evRows, en.attributes(), constants,
                        ouGroups.getOrDefault(en.orgUnitUid(), Set.of()));
                try {
                    final Evaluator evaluator = new Evaluator(ctx);
                    if (filterAst != null && !isTruthyObject(evaluator.eval(filterAst))) {
                        continue;
                    }
                    final Object rawVal = evaluator.eval(exprAst);
                    final Double numeric = extractPiNumeric(rawVal, spec.aggregationType());
                    if (numeric == null) {
                        continue;
                    }
                    final String distinctKey = spec.distinctTei()
                            ? (en.teiUid() != null ? en.teiUid() : en.enrollmentUid())
                            : (spec.distinctEnrollment() ? en.enrollmentUid() : null);
                    accumulatePiKeys(buckets, axes, spec.uid(), matchedPe, en.orgUnitUid(),
                            customDims, numeric, distinctKey);
                } catch (final RuntimeException ignored) { }
            }
            emitPiBucketRows(rows, axes, buckets, spec, includeNumDen);
        }
    }

    private static void accumulatePiKeys(
            final Map<List<String>, PiAccumulator> buckets,
            final List<String> axes,
            final String dxUid,
            final List<String> matchedPe,
            final String orgUnitUid,
            final Map<String, ResolvedCustomDimension> customDims,
            final double numeric,
            final String distinctKey) {
        for (final String pe : matchedPe) {
            List<List<String>> keys = List.of(new ArrayList<>());
            for (final String ax : axes) {
                final List<String> candidates;
                if ("dx".equals(ax)) {
                    candidates = List.of(dxUid);
                } else if ("pe".equals(ax)) {
                    candidates = List.of(pe);
                } else if ("ou".equals(ax)) {
                    candidates = List.of(orgUnitUid);
                } else if (customDims.containsKey(ax)
                        && "org_unit_uid".equals(customDims.get(ax).targetColumn())) {
                    final Set<String> grps = customDims.get(ax).memberToItems().get(orgUnitUid);
                    candidates = grps == null ? List.of() : new ArrayList<>(grps);
                } else {
                    candidates = List.of("");
                }
                if (candidates.isEmpty()) {
                    keys = List.of();
                    break;
                }
                final List<List<String>> next = new ArrayList<>();
                for (final List<String> prefix : keys) {
                    for (final String c : candidates) {
                        final List<String> copy = new ArrayList<>(prefix.size() + 1);
                        copy.addAll(prefix);
                        copy.add(c);
                        next.add(copy);
                    }
                }
                keys = next;
            }
            for (final List<String> key : keys) {
                buckets.computeIfAbsent(key, k -> new PiAccumulator()).add(numeric, distinctKey);
            }
        }
    }

    private static void emitPiBucketRows(
            final List<List<Object>> rows,
            final List<String> axes,
            final Map<List<String>, PiAccumulator> buckets,
            final ProgramIndicatorSpec spec,
            final boolean includeNumDen) {
        for (final Map.Entry<List<String>, PiAccumulator> e : buckets.entrySet()) {
            final Double res = e.getValue().result(spec.aggregationType(),
                    spec.distinctTei() || spec.distinctEnrollment());
            if (res == null) {
                continue;
            }
            final double rounded = roundIndicatorValue(res, spec.decimals());
            final List<Object> row = new ArrayList<>(axes.size() + (includeNumDen ? 6 : 1));
            row.addAll(e.getKey());
            row.add(formatDouble(rounded));
            if (includeNumDen) {
                appendEmptyNumDen(row);
            }
            rows.add(row);
        }
    }

    private Map<String, ProgramIndicatorSpec> loadProgramIndicatorSpecs(final List<String> uids) {
        final Map<String, ProgramIndicatorSpec> out = new LinkedHashMap<>();
        if (uids.isEmpty()) {
            return out;
        }
        try {
            final List<Map<String, Object>> found = jdbc.queryForList(
                    "SELECT dhis2_uid, payload::text AS payload "
                            + "FROM der.metadata_catalog_item "
                            + "WHERE resource = 'programIndicators' AND dhis2_uid IN ("
                            + placeholders(uids.size()) + ")",
                    uids.toArray());
            for (final Map<String, Object> r : found) {
                final String uid = String.valueOf(r.get("dhis2_uid"));
                final JsonNode p = parseJson(String.valueOf(r.get("payload")));
                final String progUid = p.path("program").path("id").asText("");
                final String expr = p.path("expression").asText("");
                if (progUid.isBlank() || expr.isBlank()) {
                    continue;
                }
                final String filter = p.path("filter").asText(null);
                final String analyticsType = p.path("analyticsType").asText("EVENT");
                final String aggType = p.path("aggregationType").asText("COUNT");
                final Integer decimals = p.has("decimals") && p.get("decimals").isInt()
                        ? p.get("decimals").asInt() : null;
                final String dateAnchor = resolvePiDateAnchor(p, analyticsType);
                final boolean distinctTei = expr.contains("V{tei_count}");
                final boolean distinctEnroll = expr.contains("V{enrollment_count}");
                final boolean needsParent = distinctTei || distinctEnroll
                        || expr.contains("A{") || expr.contains("V{enrollment_")
                        || expr.contains("V{incident_") || expr.contains("V{tei_")
                        || (filter != null && (filter.contains("A{") || filter.contains("V{enrollment_")
                                || filter.contains("V{incident_")))
                        || !"EVENT_DATE".equals(dateAnchor);
                out.put(uid, new ProgramIndicatorSpec(
                        uid, progUid, analyticsType, aggType, expr, filter, decimals,
                        dateAnchor, distinctTei, distinctEnroll, needsParent));
            }
        } catch (final RuntimeException ignored) { }
        return out;
    }

    private static String resolvePiDateAnchor(final JsonNode p, final String analyticsType) {
        final JsonNode boundaries = p.get("analyticsPeriodBoundaries");
        if (boundaries != null && boundaries.isArray()) {
            for (final JsonNode b : boundaries) {
                final String target = b.path("boundaryTarget").asText("").toUpperCase(Locale.ROOT);
                if ("ENROLLMENT_DATE".equals(target)) {
                    return "ENROLLMENT_DATE";
                }
                if ("INCIDENT_DATE".equals(target)) {
                    return "INCIDENT_DATE";
                }
                if ("EVENT_DATE".equals(target)) {
                    return "EVENT_DATE";
                }
            }
        }
        return "ENROLLMENT".equalsIgnoreCase(analyticsType) ? "ENROLLMENT_DATE" : "EVENT_DATE";
    }

    private record LoadedPiEvent(
            String eventUid,
            String stageUid,
            String orgUnitUid,
            LocalDate occurredDate,
            String status,
            String enrollmentUid,
            String teiUid,
            LocalDate enrollmentDate,
            LocalDate incidentDate,
            Map<String, Object> dataValues,
            Map<String, Object> attributes) { }

    private List<LoadedPiEvent> loadPiEvents(final String programUid,
                                             final List<String> orgUnits,
                                             final LocalDate[] dateBounds,
                                             final boolean joinParent) {
        final Map<String, LoadedPiEvent> byUid = new LinkedHashMap<>();
        // 1. Canonical tracker events (der.edge_tracker_event)
        try {
            final List<Object> params = new ArrayList<>();
            final StringBuilder sql = new StringBuilder();
            if (joinParent) {
                sql.append("SELECT ev.event_uid, ev.program_stage_uid, ev.org_unit_uid, "
                        + "ev.occurred_date, ev.status, ev.enrollment_uid, ev.data_values::text AS dv, "
                        + "en.tei_uid, en.enrollment_date, en.incident_date, t.attributes::text AS attrs "
                        + "FROM der.edge_tracker_event ev "
                        + "LEFT JOIN der.edge_enrollment en ON en.enrollment_uid = ev.enrollment_uid "
                        + "LEFT JOIN der.tracked_entity t ON t.tei_uid = en.tei_uid "
                        + "WHERE ev.program_uid = ?");
            } else {
                sql.append("SELECT ev.event_uid, ev.program_stage_uid, ev.org_unit_uid, "
                        + "ev.occurred_date, ev.status, ev.enrollment_uid, ev.data_values::text AS dv "
                        + "FROM der.edge_tracker_event ev WHERE ev.program_uid = ?");
            }
            params.add(programUid);
            appendInClause(sql, params, "ev.org_unit_uid", orgUnits);
            appendDateRangeClause(sql, params, "ev.occurred_date", dateBounds, false);
            sql.append(" LIMIT 50000");
            jdbc.query(sql.toString(), rs -> {
                final String uid = rs.getString("event_uid");
                final var d = rs.getDate("occurred_date");
                if (d == null) {
                    return;
                }
                final Map<String, Object> dvs = EventExpressionContext.parseDataValues(
                        MAPPER, rs.getString("dv"));
                String tei = null;
                LocalDate enDate = null;
                LocalDate incDate = null;
                Map<String, Object> attrs = Map.of();
                if (joinParent) {
                    tei = rs.getString("tei_uid");
                    final var ed = rs.getDate("enrollment_date");
                    final var id = rs.getDate("incident_date");
                    enDate = ed == null ? null : ed.toLocalDate();
                    incDate = id == null ? null : id.toLocalDate();
                    attrs = EnrollmentExpressionContext.parseAttributes(MAPPER, rs.getString("attrs"));
                }
                byUid.put(uid, new LoadedPiEvent(
                        uid, rs.getString("program_stage_uid"), rs.getString("org_unit_uid"),
                        d.toLocalDate(), rs.getString("status"),
                        rs.getString("enrollment_uid"), tei, enDate, incDate, dvs, attrs));
            }, params.toArray());
        } catch (final RuntimeException ignored) { }

        // 2. Single-event / legacy events (der.event + batch-loaded der.event_data_value)
        try {
            final List<Object> params = new ArrayList<>();
            final StringBuilder sql = new StringBuilder(
                    "SELECT event_id, program_stage_uid, org_unit_uid, occurred_at, status "
                            + "FROM der.event WHERE program_uid = ?");
            params.add(programUid);
            appendInClause(sql, params, "org_unit_uid", orgUnits);
            appendDateRangeClause(sql, params, "occurred_at", dateBounds, true);
            sql.append(" LIMIT 50000");
            final List<Map<String, Object>> evRows = jdbc.queryForList(sql.toString(), params.toArray());
            final List<Object> missingIds = new ArrayList<>();
            for (final Map<String, Object> r : evRows) {
                final String uid = String.valueOf(r.get("event_id"));
                if (!byUid.containsKey(uid)) {
                    missingIds.add(r.get("event_id"));
                }
            }
            final Map<String, Map<String, Object>> batchDvs = loadBatchEventDataValues(missingIds);
            for (final Map<String, Object> r : evRows) {
                final String uid = String.valueOf(r.get("event_id"));
                if (byUid.containsKey(uid)) {
                    continue;
                }
                final Object tsObj = r.get("occurred_at");
                final String ts = tsObj == null ? "" : tsObj.toString();
                final LocalDate day = ExpressionContext.asDate(ts);
                if (day == null) {
                    continue;
                }
                byUid.put(uid, new LoadedPiEvent(
                        uid,
                        r.get("program_stage_uid") == null ? null : r.get("program_stage_uid").toString(),
                        String.valueOf(r.get("org_unit_uid")),
                        day,
                        r.get("status") == null ? "ACTIVE" : r.get("status").toString(),
                        null, null, null, null,
                        batchDvs.getOrDefault(uid, Map.of()),
                        Map.of()));
            }
        } catch (final RuntimeException ignored) { }
        return new ArrayList<>(byUid.values());
    }

    private Map<String, Map<String, Object>> loadBatchEventDataValues(final List<Object> eventIds) {
        final Map<String, Map<String, Object>> out = new HashMap<>();
        if (eventIds.isEmpty()) {
            return out;
        }
        final int chunkSize = 500;
        for (int i = 0; i < eventIds.size(); i += chunkSize) {
            final List<Object> chunk = eventIds.subList(i, Math.min(i + chunkSize, eventIds.size()));
            try {
                jdbc.query(
                        "SELECT event_id::text AS eid, data_element_uid, value_text "
                                + "FROM der.event_data_value WHERE event_id IN ("
                                + placeholders(chunk.size()) + ")",
                        rs -> {
                            final String eid = rs.getString("eid");
                            final String de = rs.getString("data_element_uid");
                            final String val = rs.getString("value_text");
                            out.computeIfAbsent(eid, k -> new LinkedHashMap<>())
                                    .put(de, parseTypedScalar(val));
                        },
                        chunk.toArray());
            } catch (final RuntimeException ignored) { }
        }
        return out;
    }

    private record LoadedPiEnrollment(
            String enrollmentUid,
            String teiUid,
            String orgUnitUid,
            LocalDate enrollmentDate,
            LocalDate incidentDate,
            String status,
            Map<String, Object> attributes) { }

    private List<LoadedPiEnrollment> loadPiEnrollments(final String programUid,
                                                       final List<String> orgUnits,
                                                       final LocalDate[] dateBounds) {
        final List<LoadedPiEnrollment> out = new ArrayList<>();
        try {
            final List<Object> params = new ArrayList<>();
            final StringBuilder sql = new StringBuilder(
                    "SELECT e.enrollment_uid, e.tei_uid, e.org_unit_uid, e.enrollment_date, "
                            + "e.incident_date, e.status, t.attributes::text AS attrs "
                            + "FROM der.edge_enrollment e "
                            + "LEFT JOIN der.tracked_entity t ON t.tei_uid = e.tei_uid "
                            + "WHERE e.program_uid = ?");
            params.add(programUid);
            appendInClause(sql, params, "e.org_unit_uid", orgUnits);
            appendDateRangeClause(sql, params, "e.enrollment_date", dateBounds, false);
            sql.append(" LIMIT 50000");
            jdbc.query(sql.toString(), rs -> {
                final var ed = rs.getDate("enrollment_date");
                final var id = rs.getDate("incident_date");
                out.add(new LoadedPiEnrollment(
                        rs.getString("enrollment_uid"),
                        rs.getString("tei_uid"),
                        rs.getString("org_unit_uid"),
                        ed == null ? null : ed.toLocalDate(),
                        id == null ? null : id.toLocalDate(),
                        rs.getString("status"),
                        EnrollmentExpressionContext.parseAttributes(MAPPER, rs.getString("attrs"))));
            }, params.toArray());
        } catch (final RuntimeException ignored) { }
        return out;
    }

    private Map<String, List<EnrollmentExpressionContext.EventRow>> loadEventsGroupedByEnrollment(
            final List<String> enrollmentUids) {
        final Map<String, List<EnrollmentExpressionContext.EventRow>> out = new HashMap<>();
        if (enrollmentUids.isEmpty()) {
            return out;
        }
        final int chunkSize = 500;
        for (int i = 0; i < enrollmentUids.size(); i += chunkSize) {
            final List<String> chunk = enrollmentUids.subList(
                    i, Math.min(i + chunkSize, enrollmentUids.size()));
            try {
                jdbc.query(
                        "SELECT enrollment_uid, event_uid, program_stage_uid, occurred_date, "
                                + "updated_at, status, data_values::text AS dv "
                                + "FROM der.edge_tracker_event WHERE enrollment_uid IN ("
                                + placeholders(chunk.size()) + ") "
                                + "ORDER BY occurred_date DESC, updated_at DESC",
                        rs -> {
                            final String enUid = rs.getString("enrollment_uid");
                            final var od = rs.getDate("occurred_date");
                            final var ua = rs.getTimestamp("updated_at");
                            out.computeIfAbsent(enUid, k -> new ArrayList<>())
                                    .add(new EnrollmentExpressionContext.EventRow(
                                            rs.getString("event_uid"),
                                            rs.getString("program_stage_uid"),
                                            od == null ? null : od.toLocalDate(),
                                            ua == null ? null : ua.toInstant().toString(),
                                            rs.getString("status"),
                                            rs.getString("dv")));
                        },
                        chunk.toArray());
            } catch (final RuntimeException ignored) { }
        }
        return out;
    }

    private Map<String, Object> loadConstantsAsObjects() {
        final Map<String, Object> out = new LinkedHashMap<>();
        loadConstants().forEach((k, v) -> out.put(k, BigDecimal.valueOf(v)));
        return out;
    }

    private Map<String, Set<String>> loadOrgUnitGroupMemberships() {
        final Map<String, Set<String>> out = new HashMap<>();
        try {
            jdbc.query(
                    "SELECT dhis2_uid, payload->>'code' AS code, "
                            + "(payload->'organisationUnits')::text AS ous "
                            + "FROM der.metadata_catalog_item "
                            + "WHERE resource = 'organisationUnitGroups'",
                    rs -> {
                        final String gid = rs.getString("dhis2_uid");
                        final String code = rs.getString("code");
                        final JsonNode arr = parseJson(rs.getString("ous"));
                        for (final String ouId : extractRefIds(arr)) {
                            final Set<String> s = out.computeIfAbsent(ouId, k -> new LinkedHashSet<>());
                            s.add(gid);
                            if (code != null && !code.isBlank()) {
                                s.add(code);
                            }
                        }
                    });
        } catch (final RuntimeException ignored) { }
        return out;
    }

    private static Object parseTypedScalar(final String raw) {
        if (raw == null) {
            return null;
        }
        final String s = raw.trim();
        if ("true".equalsIgnoreCase(s)) {
            return Boolean.TRUE;
        }
        if ("false".equalsIgnoreCase(s)) {
            return Boolean.FALSE;
        }
        try {
            return new BigDecimal(s);
        } catch (final NumberFormatException ex) {
            return raw;
        }
    }

    private static boolean isTruthyObject(final Object v) {
        if (v == null) {
            return false;
        }
        if (v instanceof Boolean b) {
            return b;
        }
        if (v instanceof BigDecimal bd) {
            return bd.signum() != 0;
        }
        if (v instanceof Number n) {
            return n.doubleValue() != 0.0;
        }
        final String s = v.toString().trim();
        return !s.isEmpty() && !"false".equalsIgnoreCase(s) && !"0".equals(s);
    }

    private static Double extractPiNumeric(final Object rawVal, final String aggType) {
        if (rawVal == null) {
            return null;
        }
        final String agg = aggType == null ? "COUNT" : aggType.toUpperCase(Locale.ROOT);
        if ("COUNT".equals(agg) || "COUNT_DISTINCT".equals(agg)) {
            if (!isTruthyObject(rawVal)) {
                return null;
            }
            if (rawVal instanceof BigDecimal bd) {
                return bd.doubleValue();
            }
            if (rawVal instanceof Number n) {
                return n.doubleValue();
            }
            return 1.0;
        }
        if (rawVal instanceof BigDecimal bd) {
            return bd.doubleValue();
        }
        if (rawVal instanceof Number n) {
            return n.doubleValue();
        }
        if (rawVal instanceof Boolean b) {
            return b ? 1.0 : 0.0;
        }
        try {
            return Double.parseDouble(rawVal.toString().trim());
        } catch (final NumberFormatException ex) {
            return null;
        }
    }

    private static final class PiAccumulator {
        private double sum = 0.0;
        private double sumSq = 0.0;
        private long count = 0L;
        private double min = Double.POSITIVE_INFINITY;
        private double max = Double.NEGATIVE_INFINITY;
        private final Set<String> distinctKeys = new LinkedHashSet<>();

        void add(final double value, final String distinctKey) {
            if (distinctKey != null) {
                if (!distinctKeys.add(distinctKey)) {
                    return;
                }
            }
            sum += value;
            sumSq += value * value;
            count++;
            if (value < min) {
                min = value;
            }
            if (value > max) {
                max = value;
            }
        }

        Double result(final String aggType, final boolean distinctMode) {
            if (count == 0L) {
                return null;
            }
            if (distinctMode) {
                return (double) distinctKeys.size();
            }
            final String agg = aggType == null ? "COUNT" : aggType.toUpperCase(Locale.ROOT);
            return switch (agg) {
                case "SUM" -> sum;
                case "AVERAGE", "AVG" -> sum / count;
                case "MIN" -> min;
                case "MAX" -> max;
                case "STDDEV" -> {
                    final double mean = sum / count;
                    final double var = Math.max(0.0, (sumSq / count) - (mean * mean));
                    yield Math.sqrt(var);
                }
                case "COUNT", "COUNT_DISTINCT", "DEFAULT" -> (double) count;
                default -> sum;
            };
        }
    }

    private static Double parseEventNumeric(final String raw, final String agg) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        final String trimmed = raw.trim();
        if ("COUNT".equals(agg)) {
            return 1.0;
        }
        if ("true".equalsIgnoreCase(trimmed)) {
            return 1.0;
        }
        if ("false".equalsIgnoreCase(trimmed)) {
            return 0.0;
        }
        try {
            return Double.parseDouble(trimmed);
        } catch (final NumberFormatException ex) {
            return null;
        }
    }

    // =========================================================================
    // Shared helpers
    // =========================================================================

    static void appendEmptyNumDen(final List<Object> row) {
        row.add("");
        row.add("");
        row.add("");
        row.add("");
        row.add("");
    }

    private Map<String, String> lookupCatalogNames(final String resource, final List<String> uids) {
        final Map<String, String> out = new LinkedHashMap<>();
        if (uids.isEmpty()) {
            return out;
        }
        final List<Object> params = new ArrayList<>(uids.size() + 1);
        params.add(resource);
        params.addAll(uids);
        try {
            jdbc.query(
                    "SELECT dhis2_uid, display_name FROM der.metadata_catalog_item "
                            + "WHERE resource = ? AND dhis2_uid IN (" + placeholders(uids.size()) + ")",
                    rs -> {
                        out.put(rs.getString("dhis2_uid"), rs.getString("display_name"));
                    },
                    params.toArray());
        } catch (final RuntimeException ignored) {
            // mock-safe
        }
        return out;
    }

    private Map<String, JsonNode> loadCatalogPayloads(final String resource, final List<String> uids) {
        final Map<String, JsonNode> out = new LinkedHashMap<>();
        if (uids.isEmpty()) {
            return out;
        }
        final List<Object> params = new ArrayList<>(uids.size() + 1);
        params.add(resource);
        params.addAll(uids);
        try {
            jdbc.query(
                    "SELECT dhis2_uid, payload::text AS payload FROM der.metadata_catalog_item "
                            + "WHERE resource = ? AND dhis2_uid IN (" + placeholders(uids.size()) + ")",
                    rs -> {
                        out.put(rs.getString("dhis2_uid"), parseJson(rs.getString("payload")));
                    },
                    params.toArray());
        } catch (final RuntimeException ignored) {
            // mock-safe
        }
        return out;
    }

    private Map<String, String> lookupTableNames(final String table, final Set<String> uids) {
        if (uids.isEmpty()) {
            return Map.of();
        }
        final List<String> list = new ArrayList<>(uids);
        final Map<String, String> out = new LinkedHashMap<>();
        try {
            jdbc.query(
                    "SELECT dhis2_uid, display_name FROM " + table
                            + " WHERE dhis2_uid IN (" + placeholders(list.size()) + ")",
                    rs -> {
                        out.put(rs.getString("dhis2_uid"), rs.getString("display_name"));
                    },
                    list.toArray());
        } catch (final RuntimeException ignored) {
            // mock-safe
        }
        return out;
    }

    private Map<String, String[]> lookupDeOrTeaInfo(final String table, final Set<String> uids) {
        if (uids.isEmpty()) {
            return Map.of();
        }
        final List<String> list = new ArrayList<>(uids);
        final Map<String, String[]> out = new LinkedHashMap<>();
        try {
            jdbc.query(
                    "SELECT dhis2_uid, display_name, value_type, "
                            + "payload->>'aggregationType' AS agg "
                            + "FROM " + table + " WHERE dhis2_uid IN (" + placeholders(list.size()) + ")",
                    rs -> {
                        out.put(rs.getString("dhis2_uid"), new String[] {
                                rs.getString("display_name"),
                                rs.getString("value_type"),
                                rs.getString("agg")
                        });
                    },
                    list.toArray());
        } catch (final RuntimeException ignored) {
            // mock-safe
        }
        return out;
    }

    private static List<String> extractRefIds(final JsonNode arr) {
        if (arr == null || !arr.isArray()) {
            return List.of();
        }
        final List<String> ids = new ArrayList<>();
        for (final JsonNode n : arr) {
            final String id = n.path("id").asText("");
            if (!id.isEmpty()) {
                ids.add(id);
            }
        }
        return ids;
    }

    private static JsonNode parseJson(final String text) {
        if (text == null || text.isBlank()) {
            return MAPPER.createObjectNode();
        }
        try {
            return MAPPER.readTree(text);
        } catch (final Exception ex) {
            return MAPPER.createObjectNode();
        }
    }

    private static List<String> unionDistinct(final List<String> a, final List<String> b) {
        final Set<String> s = new LinkedHashSet<>();
        if (a != null) {
            s.addAll(a);
        }
        if (b != null) {
            s.addAll(b);
        }
        return new ArrayList<>(s);
    }

    private static void appendInClause(final StringBuilder sb, final List<Object> params,
                                       final String column, final List<String> values) {
        if (values == null || values.isEmpty()) {
            return;
        }
        if (sb.length() > 0) {
            sb.append(" AND ");
        }
        sb.append(column).append(" IN (");
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append('?');
            params.add(values.get(i));
        }
        sb.append(')');
    }

    private static String placeholders(final int n) {
        return String.join(",", Collections.nCopies(Math.max(1, n), "?"));
    }

    static String formatDouble(final double d) {
        if (d == Math.floor(d) && !Double.isInfinite(d)) {
            return Long.toString((long) d);
        }
        return BigDecimal.valueOf(d).stripTrailingZeros().toPlainString();
    }

    private record LocalEventSample(String orgUnitUid, String isoDay, String rawValue) { }

    private static final class AggAccumulator {
        private double sum = 0.0;
        private long count = 0L;
        private double min = Double.POSITIVE_INFINITY;
        private double max = Double.NEGATIVE_INFINITY;

        void add(final double value, final long rowCount) {
            sum += value;
            count += rowCount;
            if (value < min) {
                min = value;
            }
            if (value > max) {
                max = value;
            }
        }

        double result(final String agg) {
            return switch (agg.toUpperCase(Locale.ROOT)) {
                case "AVG" -> count == 0 ? 0.0 : sum / count;
                case "COUNT" -> count;
                case "MIN" -> count == 0 ? 0.0 : min;
                case "MAX" -> count == 0 ? 0.0 : max;
                default -> sum;
            };
        }
    }
}
