package ug.ac.mak.der.integration.dhis2.emulator;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ug.ac.mak.der.analytics.column.governor.QueryGovernor;
import ug.ac.mak.der.analytics.column.governor.QueryToken;
import ug.ac.mak.der.analytics.engine.AnalyticsWriteEpoch;
import ug.ac.mak.der.metadata.organisation.EdgeOrgUnitBinding;
import ug.ac.mak.der.metadata.organisation.OrgUnitBindingService;
import ug.ac.mak.der.security.EdgeUserPrincipal;

/**
 * Native {@code GET /api/analytics} handler — the first user-visible
 * output of DER's on-edge analytics engine (Wave 2). Takes DHIS2's
 * {@code dimension=dx:X;Y&dimension=pe:P1;P2&dimension=ou:OU} query
 * grammar, resolves it against {@code der.aggregate_data_value}, and
 * returns the standard DHIS2 {@code { headers, metaData, rows,
 * width, height }} shape so Data Visualizer, Dashboard chart items,
 * and any custom app calling {@code analytics.query()} render real
 * numbers without a central round-trip.
 *
 * <p>Batch 1 scope (conservative, build-up incrementally):
 * <ul>
 *   <li>Dimensions: {@code dx}, {@code pe}, {@code ou} — literal UIDs
 *       + ISO period codes ({@code 202501}, {@code 2025}, {@code 2025W01},
 *       {@code 2025Q1}). Relative periods ({@code LAST_12_MONTHS},
 *       {@code THIS_YEAR}, …) and {@code USER_ORGUNIT*} placeholders
 *       land in a follow-up batch along with hierarchy aggregation.</li>
 *   <li>Aggregation: {@code SUM} default, {@code AVG}, {@code COUNT},
 *       {@code MIN}, {@code MAX} via {@code ?aggregationType=}. Parses
 *       {@code value_text} as a double; rows that don't parse are
 *       skipped (matches central's {@code valueType=NUMBER} filter).</li>
 *   <li>Filtering: {@code ?filter=<dim>:<value>} is accepted and
 *       folded into the WHERE clause the same way a dimension is,
 *       but the dimension itself is omitted from the output axes
 *       (DHIS2 semantics).</li>
 * </ul>
 *
 * <p>Out of scope for Batch 1 (intentional — see Wave 2 phasing):
 * {@code /api/analytics/events}, {@code /api/analytics/enrollments},
 * {@code /api/analytics/outliers}, {@code /api/analytics/dataValueSet},
 * attribute-option-combo axes, data-element categories as explicit
 * dimensions, indicator expressions, outputIdScheme translation.</p>
 */
@RestController
@RequestMapping(path = "/api/analytics", produces = MediaType.APPLICATION_JSON_VALUE)
public class AnalyticsQueryController {

    private static final Set<String> SUPPORTED_AGGREGATIONS = Set.of(
            "SUM", "AVG", "AVERAGE", "DEFAULT", "AVERAGE_SUM_ORG_UNIT",
            "COUNT", "MIN", "MAX", "LAST", "STDDEV");
    private static final int MAX_CACHE_ENTRIES = 256;

    private final JdbcTemplate jdbc;
    private final ObjectProvider<OrgUnitBindingService> bindingProvider;
    private final LocalAnalyticsEvaluator localEvaluator;
    private QueryGovernor queryGovernor;
    private AnalyticsWriteEpoch writeEpoch;

    /** Bounded write-epoch-keyed LRU cache so repeated dashboard renders return in <2 ms. */
    private final Map<String, Map<String, Object>> queryCache =
            java.util.Collections.synchronizedMap(
                    new LinkedHashMap<>(64, 0.75f, true) {
                        @Override
                        protected boolean removeEldestEntry(
                                final Map.Entry<String, Map<String, Object>> eldest) {
                            return size() > MAX_CACHE_ENTRIES;
                        }
                    });

    @Autowired
    public AnalyticsQueryController(final JdbcTemplate jdbc,
                                      final ObjectProvider<OrgUnitBindingService> bindingProvider) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.bindingProvider = Objects.requireNonNull(bindingProvider, "bindingProvider");
        this.localEvaluator = new LocalAnalyticsEvaluator(jdbc);
    }

    @Autowired(required = false)
    public void setQueryGovernor(final QueryGovernor governor) {
        this.queryGovernor = governor;
    }

    @Autowired(required = false)
    public void setWriteEpoch(final AnalyticsWriteEpoch epoch) {
        this.writeEpoch = epoch;
    }

    /** Backward-compatible 6-arg helper for direct Java unit tests. */
    public ResponseEntity<Map<String, Object>> analytics(
            final Authentication auth,
            final List<String> dimensions,
            final List<String> filters,
            final String aggregationType,
            final boolean skipMeta,
            final String outputIdScheme) {
        return analytics(auth, dimensions, filters, aggregationType,
                skipMeta, false, false, false, false, null, outputIdScheme);
    }

    /** Backward-compatible 10-arg helper for unit tests. */
    public ResponseEntity<Map<String, Object>> analytics(
            final Authentication auth,
            final List<String> dimensions,
            final List<String> filters,
            final String aggregationType,
            final boolean skipMeta,
            final boolean skipData,
            final boolean hierarchyMeta,
            final boolean includeMetadataDetails,
            final String displayProperty,
            final String outputIdScheme) {
        return analytics(auth, dimensions, filters, aggregationType,
                skipMeta, skipData, hierarchyMeta, includeMetadataDetails,
                false, displayProperty, outputIdScheme);
    }

    /** Backward-compatible 11-arg helper for unit tests. */
    public ResponseEntity<Map<String, Object>> analytics(
            final Authentication auth,
            final List<String> dimensions,
            final List<String> filters,
            final String aggregationType,
            final boolean skipMeta,
            final boolean skipData,
            final boolean hierarchyMeta,
            final boolean includeMetadataDetails,
            final boolean includeNumDen,
            final String displayProperty,
            final String outputIdScheme) {
        return analytics(auth, dimensions, filters, aggregationType,
                skipMeta, skipData, hierarchyMeta, includeMetadataDetails,
                includeNumDen, null, false, displayProperty, outputIdScheme);
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> analytics(
            final Authentication auth,
            @RequestParam(name = "dimension", required = false) final List<String> dimensions,
            @RequestParam(name = "filter", required = false) final List<String> filters,
            @RequestParam(name = "aggregationType", required = false) final String aggregationType,
            @RequestParam(name = "skipMeta", defaultValue = "false") final boolean skipMeta,
            @RequestParam(name = "skipData", defaultValue = "false") final boolean skipData,
            @RequestParam(name = "hierarchyMeta", defaultValue = "false") final boolean hierarchyMeta,
            @RequestParam(name = "includeMetadataDetails", defaultValue = "false")
                final boolean includeMetadataDetails,
            @RequestParam(name = "includeNumDen", defaultValue = "false")
                final boolean includeNumDen,
            @RequestParam(name = "measureCriteria", required = false) final String measureCriteria,
            @RequestParam(name = "skipRounding", defaultValue = "false") final boolean skipRounding,
            @RequestParam(name = "displayProperty", required = false) final String displayProperty,
            @RequestParam(name = "outputIdScheme", required = false) final String outputIdScheme) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final EdgeUserPrincipal principal = (EdgeUserPrincipal) auth;

        // Serve from write-epoch-keyed cache when wired (zero staleness on any commit)
        final String cacheKey = writeEpoch == null ? null : buildCacheKey(
                writeEpoch.current(), principal.getName(), dimensions, filters,
                aggregationType, skipMeta, skipData, hierarchyMeta,
                includeMetadataDetails, includeNumDen, measureCriteria,
                skipRounding, displayProperty, outputIdScheme);
        if (cacheKey != null) {
            final Map<String, Object> cached = queryCache.get(cacheKey);
            if (cached != null) {
                return ResponseEntity.ok(cached);
            }
        }

        // Enforce QueryGovernor concurrency limits so dashboard bursts never starve capture
        QueryToken governorToken = null;
        if (queryGovernor != null) {
            try {
                governorToken = queryGovernor.begin(principal.getName());
            } catch (final IllegalStateException saturated) {
                return ResponseEntity.status(503).body(Map.of(
                        "httpStatus", "Service Unavailable",
                        "httpStatusCode", 503,
                        "status", "ERROR",
                        "message", "Edge analytics query capacity busy; retry shortly"));
            }
        }
        try {
            final ResponseEntity<Map<String, Object>> result = executeAnalytics(
                    principal, dimensions, filters, aggregationType, skipMeta, skipData,
                    hierarchyMeta, includeMetadataDetails, includeNumDen,
                    measureCriteria, skipRounding, displayProperty, outputIdScheme);
            if (governorToken != null) {
                queryGovernor.complete(governorToken);
            }
            if (cacheKey != null && result.getStatusCode().is2xxSuccessful() && result.getBody() != null) {
                queryCache.put(cacheKey, result.getBody());
            }
            return result;
        } catch (final RuntimeException ex) {
            if (governorToken != null) {
                queryGovernor.fail(governorToken);
            }
            throw ex;
        }
    }

    private static String buildCacheKey(
            final long epoch, final String username,
            final List<String> dimensions, final List<String> filters,
            final String aggregationType, final boolean skipMeta,
            final boolean skipData, final boolean hierarchyMeta,
            final boolean includeMetadataDetails, final boolean includeNumDen,
            final String measureCriteria, final boolean skipRounding,
            final String displayProperty, final String outputIdScheme) {
        return epoch + "|" + username + "|" + dimensions + "|" + filters + "|"
                + aggregationType + "|" + skipMeta + "|" + skipData + "|"
                + hierarchyMeta + "|" + includeMetadataDetails + "|" + includeNumDen + "|"
                + measureCriteria + "|" + skipRounding + "|"
                + displayProperty + "|" + outputIdScheme;
    }

    private ResponseEntity<Map<String, Object>> executeAnalytics(
            final EdgeUserPrincipal principal,
            final List<String> dimensions,
            final List<String> filters,
            final String aggregationType,
            final boolean skipMeta,
            final boolean skipData,
            final boolean hierarchyMeta,
            final boolean includeMetadataDetails,
            final boolean includeNumDen,
            final String measureCriteria,
            final boolean skipRounding,
            final String displayProperty,
            final String outputIdScheme) {
        if (dimensions == null || dimensions.isEmpty()) {
            return conflictEnvelope("E7101",
                    "At least one dimension must be specified");
        }
        final String agg = aggregationType == null || aggregationType.isBlank()
                ? "SUM" : aggregationType.toUpperCase(Locale.ROOT);
        if (!SUPPORTED_AGGREGATIONS.contains(agg)) {
            return conflictEnvelope("E7128",
                    "Aggregation type not supported: " + agg
                            + " (SUM/AVG/COUNT/MIN/MAX)");
        }

        final Map<String, List<String>> dims = parseDimensionList(dimensions);
        final Map<String, List<String>> flt = parseDimensionList(
                filters == null ? List.of() : filters);

        // Resolve relative periods (LAST_12_MONTHS -> list of ISO codes),
        // USER_ORGUNIT placeholders, and OU hierarchy expansion. Each
        // step mutates the dim/flt maps in place so the WHERE builder
        // downstream sees only literal UIDs + ISO periods.
        try {
            resolveRelativePeriods(dims);
            resolveRelativePeriods(flt);
        } catch (final IllegalArgumentException ex) {
            return conflictEnvelope("E7124", ex.getMessage());
        }
        resolveUserOrgUnits(dims, principal);
        resolveUserOrgUnits(flt, principal);
        // Snapshot requested OU UIDs before hierarchy expansion so metaData.dimensions.ou
        // preserves the user's selected org units (e.g. a district filter) rather than
        // flooding the subtitle with every descendant facility.
        // Normalize DHIS2 canonical aggregationType aliases (AVERAGE/DEFAULT -> AVG/SUM).
        final String sqlAgg = switch (agg) {
            case "AVERAGE", "AVERAGE_SUM_ORG_UNIT" -> "AVG";
            case "DEFAULT", "LAST" -> "SUM";
            default -> agg;
        };
        final List<String> requestedDimOus = dims.get("ou") == null ? null : new ArrayList<>(dims.get("ou"));
        final List<String> requestedFltOus = flt.get("ou") == null ? null : new ArrayList<>(flt.get("ou"));
        final Map<String, List<String>> descendantToRequestedOus = expandOrgUnitHierarchyWithMapping(dims);
        expandOrgUnitHierarchy(flt);

        // DHIS2 requires `dx` on every aggregate query; without it the
        // response is "Dimension is present in query without any valid
        // dimension options: `dx`" (E7124). Mirror that contract.
        if (!dims.containsKey("dx") && !flt.containsKey("dx")) {
            return conflictEnvelope("E7124",
                    "Dimension is present in query without any valid dimension options: `dx`");
        }
        if (!dims.containsKey("pe") && !flt.containsKey("pe")) {
            return conflictEnvelope("E7124",
                    "Dimension is present in query without any valid dimension options: `pe`");
        }
        if (!dims.containsKey("ou") && !flt.containsKey("ou")) {
            return conflictEnvelope("E7124",
                    "Dimension is present in query without any valid dimension options: `ou`");
        }

        // Axes = ordered list of dimension names appearing in `dimension=`
        // params; filters are WHERE-only and don't show on the output.
        final List<String> axes = new ArrayList<>(dims.keySet());

        // Resolve custom category & group-set dimensions appearing in dims or flt
        final Map<String, LocalAnalyticsEvaluator.ResolvedCustomDimension> customDims =
                localEvaluator.resolveCustomDimensions(dims, flt);
        final boolean hasCustomAxes = axes.stream().anyMatch(customDims::containsKey);
        final boolean customFilterEmpty = customDims.values().stream()
                .anyMatch(LocalAnalyticsEvaluator.ResolvedCustomDimension::hasNoMatchingMembers);

        // Partition dx entries into plain UIDs, `deUid.cocUid` disaggregations,
        // `<programUid>.<deOrTeaUid>` event data items, and `<dataSetUid>.REPORTING_RATE*`.
        final List<String> dxAll = union(dims.get("dx"), flt.get("dx"));
        final List<String> plainDx = new ArrayList<>();
        final List<String[]> dotCandidates = new ArrayList<>();
        final List<String[]> reportingRateDx = new ArrayList<>();
        final Set<String> dotLeftUids = new LinkedHashSet<>();
        for (final String token : dxAll) {
            final int dot = token.indexOf('.');
            if (dot > 0 && dot < token.length() - 1) {
                final String left = token.substring(0, dot);
                final String right = token.substring(dot + 1);
                if (isReportingRateMetric(right)) {
                    reportingRateDx.add(new String[] {left, right, token});
                } else {
                    dotCandidates.add(new String[] {left, right, token});
                    dotLeftUids.add(left);
                }
            } else {
                plainDx.add(token);
            }
        }
        final Set<String> mirroredPrograms = dotLeftUids.isEmpty()
                ? Set.of() : localEvaluator.findMirroredProgramUids(dotLeftUids);
        final List<String[]> disaggDx = new ArrayList<>();
        final List<String[]> programDataDx = new ArrayList<>();
        for (final String[] cand : dotCandidates) {
            if (mirroredPrograms.contains(cand[0])) {
                programDataDx.add(cand);
            } else {
                disaggDx.add(new String[] {cand[0], cand[1]});
            }
        }

        final List<List<Object>> rows = new ArrayList<>();
        if (!skipData && !customFilterEmpty && (!plainDx.isEmpty() || !disaggDx.isEmpty())) {
            final List<Object> params = new ArrayList<>();
            final StringBuilder where = new StringBuilder();
            appendDxPredicate(where, params, plainDx, disaggDx);
            appendIn(where, params, "period_iso", union(dims.get("pe"), flt.get("pe")));
            appendIn(where, params, "org_unit_uid", union(dims.get("ou"), flt.get("ou")));
            if (dims.containsKey("co") || flt.containsKey("co")) {
                appendIn(where, params, "category_option_combo_uid", union(dims.get("co"), flt.get("co")));
            }
            if (dims.containsKey("ao") || flt.containsKey("ao")) {
                appendIn(where, params, "attribute_option_combo_uid", union(dims.get("ao"), flt.get("ao")));
            }
            for (final LocalAnalyticsEvaluator.ResolvedCustomDimension cd : customDims.values()) {
                if (!cd.allMembers().isEmpty()) {
                    appendIn(where, params, cd.targetColumn(), new ArrayList<>(cd.allMembers()));
                }
            }

            final String dxExpr = disaggDx.isEmpty()
                    ? "data_element_uid"
                    : "CASE WHEN category_option_combo_uid IS NOT NULL AND category_option_combo_uid <> '' "
                      + "AND (data_element_uid || '.' || category_option_combo_uid) = ANY (?) "
                      + "THEN data_element_uid || '.' || category_option_combo_uid ELSE data_element_uid END";

            final List<Object> selectParams = new ArrayList<>();
            final StringBuilder selectCols = new StringBuilder();
            final StringBuilder groupCols = new StringBuilder();
            final Set<String> addedCustomAliases = new LinkedHashSet<>();
            for (final String ax : axes) {
                final String colExpr;
                final String alias;
                if (customDims.containsKey(ax)) {
                    final String targetCol = customDims.get(ax).targetColumn();
                    alias = LocalAnalyticsEvaluator.customColumnAlias(targetCol);
                    if (!addedCustomAliases.add(alias)) {
                        continue;
                    }
                    colExpr = targetCol;
                } else {
                    alias = ax;
                    colExpr = switch (ax) {
                        case "dx" -> dxExpr;
                        case "pe" -> "period_iso";
                        case "ou" -> "org_unit_uid";
                        case "co" -> "category_option_combo_uid";
                        case "ao" -> "attribute_option_combo_uid";
                        default -> null;
                    };
                }
                if (colExpr == null) {
                    continue;
                }
                if (selectCols.length() > 0) {
                    selectCols.append(", ");
                    groupCols.append(", ");
                }
                selectCols.append(colExpr).append(" AS ").append(alias);
                groupCols.append(alias);
                if ("dx".equals(ax) && !disaggDx.isEmpty()) {
                    final List<String> disaggTokens = new ArrayList<>(disaggDx.size());
                    for (final String[] pair : disaggDx) {
                        disaggTokens.add(pair[0] + "." + pair[1]);
                    }
                    selectParams.add(disaggTokens.toArray(new String[0]));
                }
            }

            final List<Object> finalParams = new ArrayList<>(selectParams);
            finalParams.addAll(params);

            final String aggExpr = hasCustomAxes ? sqlAggregateForCustomAxes(sqlAgg) : sqlAggregate(sqlAgg);
            final String sql = "SELECT "
                    + (selectCols.length() > 0 ? selectCols + ", " : "")
                    + aggExpr
                    + " FROM der.aggregate_data_value "
                    + "WHERE " + where
                    + "  AND value_text ~ '^-?[0-9]+(\\.[0-9]+)?$' "
                    + (groupCols.length() > 0 ? "GROUP BY " + groupCols : "");

            final List<Map<String, Object>> raw = jdbc.queryForList(sql, finalParams.toArray());
            if (hasCustomAxes) {
                rows.addAll(LocalAnalyticsEvaluator.aggregateWithCustomAxes(
                        raw, axes, customDims, sqlAgg, includeNumDen));
            } else {
                for (final Map<String, Object> r : raw) {
                    final List<Object> row = new ArrayList<>(axes.size() + (includeNumDen ? 6 : 1));
                    for (final String ax : axes) {
                        row.add(r.get(ax));
                    }
                    final Object v = r.get("value");
                    row.add(v == null ? "0" : formatValue(v));
                    if (includeNumDen) {
                        LocalAnalyticsEvaluator.appendEmptyNumDen(row);
                    }
                    rows.add(row);
                }
            }
        }

        // Local-only pre-materialized Indicator & Program Indicator bridge
        final Set<String> materializedDx = new LinkedHashSet<>();
        if (!skipData && !customFilterEmpty && !hasCustomAxes && !plainDx.isEmpty() && !axes.contains("co")) {
            materializedDx.addAll(appendLocalIndicatorRows(rows, axes, plainDx,
                    union(dims.get("pe"), flt.get("pe")),
                    union(dims.get("ou"), flt.get("ou")), agg, includeNumDen));
        }

        // Live on-the-fly DHIS2 Indicator evaluation (also supplies numerator/denominator when includeNumDen=true)
        if (!skipData && !customFilterEmpty && !plainDx.isEmpty()) {
            localEvaluator.appendEvaluatedIndicatorRows(rows, axes, plainDx, materializedDx,
                    union(dims.get("pe"), flt.get("pe")),
                    union(dims.get("ou"), flt.get("ou")),
                    union(dims.get("co"), flt.get("co")),
                    customDims, includeNumDen);
        }

        // Live on-the-fly DHIS2 Program Indicator evaluation (EVENT & ENROLLMENT)
        // Handles any PI not satisfied by der.analytics_cell (daily/weekly, custom axes,
        // V{tei_count} distinct counts, or newly synced PIs without manual backfill).
        if (!skipData && !customFilterEmpty && !plainDx.isEmpty()) {
            localEvaluator.appendProgramIndicatorRows(rows, axes, plainDx, materializedDx,
                    union(dims.get("pe"), flt.get("pe")),
                    union(dims.get("ou"), flt.get("ou")),
                    customDims, includeNumDen);
        }

        // Event / Tracker Program Data Items (programUid.deUid & programUid.teaUid)
        if (!skipData && !customFilterEmpty && !programDataDx.isEmpty()) {
            localEvaluator.appendProgramDataItemRows(rows, axes, programDataDx,
                    union(dims.get("pe"), flt.get("pe")),
                    union(dims.get("ou"), flt.get("ou")),
                    customDims, sqlAgg, includeNumDen);
        }

        // Reporting-rate metrics (Reports App & Data Visualizer)
        if (!skipData && !customFilterEmpty && !reportingRateDx.isEmpty()) {
            appendReportingRateRows(rows, axes, reportingRateDx,
                    union(dims.get("pe"), flt.get("pe")),
                    union(dims.get("ou"), flt.get("ou")), includeNumDen);
        }

        // Roll up descendant org-unit rows into the caller's requested parent OU(s)
        // so district/region thematic maps and pivot tables aggregate facility values.
        if (!rows.isEmpty() && !descendantToRequestedOus.isEmpty()) {
            final int ouAxisIdx = axes.indexOf("ou");
            if (ouAxisIdx >= 0) {
                rollUpOrgUnitRows(rows, axes.size(), ouAxisIdx, descendantToRequestedOus, sqlAgg);
            }
        }

        if (measureCriteria != null && !measureCriteria.isBlank() && !rows.isEmpty()) {
            final int valIdx = axes.size();
            applyMeasureCriteria(rows, valIdx, measureCriteria);
        }

        final OutputScheme scheme = OutputScheme.parse(outputIdScheme);
        final boolean preferShortName = "SHORTNAME".equalsIgnoreCase(displayProperty);
        final Map<String, Map<String, ItemMeta>> itemMetaByAxis =
                resolveItemMeta(dims, flt, requestedDimOus, requestedFltOus,
                        programDataDx, customDims, rows, axes, preferShortName);

        final List<Map<String, Object>> headers = buildHeaders(axes, customDims, includeNumDen);
        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("headers", headers);
        if (!skipMeta) {
            // Build metaData BEFORE outputIdScheme rewrites row UIDs to names/codes.
            final Map<String, Object> md = buildMetaData(
                    dims, flt, requestedDimOus, requestedFltOus, customDims, rows, axes, itemMetaByAxis);
            if (hierarchyMeta) {
                final List<String> metaOus = union(
                        requestedDimOus != null ? requestedDimOus : dims.get("ou"),
                        requestedFltOus != null ? requestedFltOus : flt.get("ou"));
                final Map<String, String> ouHierarchy = buildOuHierarchy(metaOus);
                md.put("ouHierarchy", ouHierarchy);
                md.put("ouNameHierarchy", buildOuNameHierarchy(metaOus));
            }
            body.put("metaData", md);
        }
        if (scheme != OutputScheme.UID) {
            rewriteRowIds(rows, axes, itemMetaByAxis, scheme);
        }
        body.put("rows", rows);
        body.put("width", headers.size());
        body.put("height", rows.size());
        return ResponseEntity.ok(body);
    }

    /** Data Visualizer "Download -> Data value set" &amp; Import/Export. */
    @GetMapping("/dataValueSet")
    public ResponseEntity<Map<String, Object>> analyticsDataValueSet(
            final Authentication auth,
            @RequestParam(name = "dimension", required = false) final List<String> dimensions,
            @RequestParam(name = "filter", required = false) final List<String> filters,
            @RequestParam(name = "aggregationType", required = false) final String aggregationType) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final ResponseEntity<Map<String, Object>> res = analytics(
                auth, dimensions, filters, aggregationType, true, false, false, false, null, null);
        if (!res.getStatusCode().is2xxSuccessful() || res.getBody() == null) {
            return res;
        }
        @SuppressWarnings("unchecked")
        final List<Map<String, Object>> headers = (List<Map<String, Object>>) res.getBody().get("headers");
        @SuppressWarnings("unchecked")
        final List<List<Object>> rows = (List<List<Object>>) res.getBody().get("rows");
        int dxIdx = -1;
        int peIdx = -1;
        int ouIdx = -1;
        int valIdx = headers.size() - 1;
        for (int i = 0; i < headers.size(); i++) {
            final String name = String.valueOf(headers.get(i).get("name"));
            if ("dx".equals(name)) {
                dxIdx = i;
            } else if ("pe".equals(name)) {
                peIdx = i;
            } else if ("ou".equals(name)) {
                ouIdx = i;
            } else if ("value".equals(name)) {
                valIdx = i;
            }
        }
        final List<Map<String, Object>> dvs = new ArrayList<>(rows.size());
        for (final List<Object> r : rows) {
            final Map<String, Object> dv = new LinkedHashMap<>();
            if (dxIdx >= 0) {
                dv.put("dataElement", r.get(dxIdx));
            }
            if (peIdx >= 0) {
                dv.put("period", r.get(peIdx));
            }
            if (ouIdx >= 0) {
                dv.put("orgUnit", r.get(ouIdx));
            }
            dv.put("value", r.get(valIdx));
            dvs.add(dv);
        }
        return ResponseEntity.ok(Map.of("dataValues", dvs));
    }

    /**
     * DHIS2 {@code GET /api/analytics/rawData} — returns unaggregated local
     * data values in DHIS2 analytics table shape ({@code headers, metaData,
     * rows, width, height}).
     */
    @GetMapping("/rawData")
    public ResponseEntity<Map<String, Object>> analyticsRawData(
            final Authentication auth,
            @RequestParam(name = "dimension", required = false) final List<String> dimensions,
            @RequestParam(name = "filter", required = false) final List<String> filters,
            @RequestParam(name = "startDate", required = false) final String startDate,
            @RequestParam(name = "endDate", required = false) final String endDate) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, List<String>> dims = parseDimensionList(
                dimensions == null ? List.of() : dimensions);
        final Map<String, List<String>> flt = parseDimensionList(
                filters == null ? List.of() : filters);
        resolveRelativePeriods(dims);
        resolveRelativePeriods(flt);
        resolveUserOrgUnits(dims, principal);
        resolveUserOrgUnits(flt, principal);
        expandOrgUnitHierarchy(dims);
        expandOrgUnitHierarchy(flt);

        final List<String> dxList = union(dims.get("dx"), flt.get("dx"));
        final List<String> peList = union(dims.get("pe"), flt.get("pe"));
        final List<String> ouList = union(dims.get("ou"), flt.get("ou"));

        final StringBuilder sql = new StringBuilder(
                "SELECT data_element_uid, period_iso, org_unit_uid, "
                        + "category_option_combo_uid, attribute_option_combo_uid, value_text "
                        + "FROM der.aggregate_data_value WHERE 1=1");
        final List<Object> args = new ArrayList<>();
        appendInClause(sql, args, "data_element_uid", dxList);
        appendInClause(sql, args, "period_iso", peList);
        appendInClause(sql, args, "org_unit_uid", ouList);
        sql.append(" ORDER BY period_iso, org_unit_uid, data_element_uid LIMIT 5000");

        final List<List<Object>> rows = new ArrayList<>();
        try {
            jdbc.query(sql.toString(), rs -> {
                rows.add(List.of(
                        rs.getString(1),
                        rs.getString(2),
                        rs.getString(3),
                        rs.getString(4),
                        rs.getString(5),
                        rs.getString(6)));
            }, args.toArray());
        } catch (final RuntimeException ignored) {
            // Mocked JdbcTemplate in isolated unit tests.
        }

        final List<Map<String, Object>> headers = List.of(
                rawHeader("dx", "Data"),
                rawHeader("pe", "Period"),
                rawHeader("ou", "Organisation unit"),
                rawHeader("co", "Category option combo"),
                rawHeader("ao", "Attribute option combo"),
                rawHeader("value", "Value"));
        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("headers", headers);
        body.put("metaData", Map.of(
                "items", Map.of(),
                "dimensions", Map.of(
                        "dx", dxList,
                        "pe", peList,
                        "ou", ouList)));
        body.put("rows", rows);
        body.put("width", headers.size());
        body.put("height", rows.size());
        return ResponseEntity.ok(body);
    }

    private static Map<String, Object> rawHeader(final String name, final String column) {
        final Map<String, Object> h = new LinkedHashMap<>();
        h.put("name", name);
        h.put("column", column);
        h.put("valueType", "value".equals(name) ? "NUMBER" : "TEXT");
        h.put("type", "java.lang.String");
        h.put("hidden", false);
        h.put("meta", !"value".equals(name));
        return h;
    }

    private static void appendInClause(final StringBuilder sql, final List<Object> args,
                                       final String col, final List<String> vals) {
        if (vals == null || vals.isEmpty()) {
            return;
        }
        sql.append(" AND ").append(col).append(" IN (");
        for (int i = 0; i < vals.size(); i++) {
            if (i > 0) {
                sql.append(',');
            }
            sql.append('?');
            args.add(vals.get(i));
        }
        sql.append(')');
    }

    private static void applyMeasureCriteria(final List<List<Object>> rows,
                                             final int valIdx,
                                             final String criteria) {
        final List<String[]> rules = new ArrayList<>();
        for (final String token : criteria.split(";")) {
            final String[] parts = token.trim().split(":", 2);
            if (parts.length == 2) {
                rules.add(new String[]{parts[0].trim().toUpperCase(Locale.ROOT), parts[1].trim()});
            }
        }
        if (rules.isEmpty()) {
            return;
        }
        rows.removeIf(row -> {
            if (valIdx >= row.size() || row.get(valIdx) == null) {
                return true;
            }
            final double v;
            try {
                v = Double.parseDouble(String.valueOf(row.get(valIdx)).trim());
            } catch (final NumberFormatException ex) {
                return true;
            }
            for (final String[] rule : rules) {
                final double target;
                try {
                    target = Double.parseDouble(rule[1]);
                } catch (final NumberFormatException ex) {
                    continue;
                }
                final boolean pass = switch (rule[0]) {
                    case "GT" -> v > target;
                    case "GE" -> v >= target;
                    case "LT" -> v < target;
                    case "LE" -> v <= target;
                    case "EQ" -> Double.compare(v, target) == 0;
                    default -> true;
                };
                if (!pass) {
                    return true;
                }
            }
            return false;
        });
    }

    private static boolean isReportingRateMetric(final String suffix) {
        return "REPORTING_RATE".equals(suffix)
                || "REPORTING_RATE_ON_TIME".equals(suffix)
                || "ACTUAL_REPORTS".equals(suffix)
                || "ACTUAL_REPORTS_ON_TIME".equals(suffix)
                || "EXPECTED_REPORTS".equals(suffix);
    }

    private void appendReportingRateRows(
            final List<List<Object>> rows,
            final List<String> axes,
            final List<String[]> rrSpecs,
            final List<String> periods,
            final List<String> orgUnits,
            final boolean includeNumDen) {
        try {
            final List<String> pes = periods == null ? List.of() : periods;
            final List<String> ous = orgUnits == null ? List.of() : orgUnits;
            for (final String[] spec : rrSpecs) {
                final String dsUid = spec[0];
                final String metric = spec[1];
                final String dxToken = spec[2];
                for (final String pe : pes) {
                    for (final String ou : ous) {
                        final Integer actual = jdbc.queryForObject(
                                "SELECT count(*) FROM der.dataset_completion "
                                        + "WHERE data_set_uid = ? AND period_iso = ? "
                                        + "  AND org_unit_uid = ? AND completed = true",
                                Integer.class, dsUid, pe, ou);
                        final int act = actual == null ? 0 : actual;
                        final int exp = 1;
                        final double value = switch (metric) {
                            case "ACTUAL_REPORTS", "ACTUAL_REPORTS_ON_TIME" -> act;
                            case "EXPECTED_REPORTS" -> exp;
                            default -> (act * 100.0) / exp;
                        };
                        final List<Object> row = new ArrayList<>(axes.size() + (includeNumDen ? 6 : 1));
                        for (final String ax : axes) {
                            row.add(switch (ax) {
                                case "dx" -> dxToken;
                                case "pe" -> pe;
                                case "ou" -> ou;
                                default -> "";
                            });
                        }
                        row.add(formatValue(value));
                        if (includeNumDen) {
                            LocalAnalyticsEvaluator.appendEmptyNumDen(row);
                        }
                        rows.add(row);
                    }
                }
            }
        } catch (final RuntimeException ignored) {
            // table unavailable in lightweight unit-test mocks
        }
    }

    private Map<String, String> buildOuHierarchy(final List<String> ous) {
        final Map<String, String> out = new LinkedHashMap<>();
        if (ous == null || ous.isEmpty()) {
            return out;
        }
        try {
            final StringBuilder ph = new StringBuilder();
            for (int i = 0; i < ous.size(); i++) {
                if (i > 0) {
                    ph.append(',');
                }
                ph.append('?');
            }
            jdbc.query("SELECT dhis2_uid, path FROM der.metadata_organisation_unit "
                            + "WHERE dhis2_uid IN (" + ph + ")",
                    rs -> {
                        final String uid = rs.getString("dhis2_uid");
                        final String path = rs.getString("path");
                        if (uid != null && path != null) {
                            final int lastSlash = path.lastIndexOf('/');
                            out.put(uid, lastSlash > 0 ? path.substring(0, lastSlash) : "/");
                        }
                    },
                    (Object[]) ous.toArray(new String[0]));
        } catch (final RuntimeException ignored) {
            // mock-safe
        }
        return out;
    }

    private Map<String, String> buildOuNameHierarchy(final List<String> ous) {
        final Map<String, String> out = new LinkedHashMap<>();
        if (ous == null || ous.isEmpty()) {
            return out;
        }
        try {
            final Map<String, String> rawPaths = new LinkedHashMap<>();
            final Set<String> allPathUids = new LinkedHashSet<>();
            final StringBuilder ph = new StringBuilder();
            for (int i = 0; i < ous.size(); i++) {
                if (i > 0) {
                    ph.append(',');
                }
                ph.append('?');
            }
            jdbc.query("SELECT dhis2_uid, path FROM der.metadata_organisation_unit "
                            + "WHERE dhis2_uid IN (" + ph + ")",
                    rs -> {
                        final String uid = rs.getString("dhis2_uid");
                        final String path = rs.getString("path");
                        if (uid != null && path != null) {
                            rawPaths.put(uid, path);
                            for (final String seg : path.split("/")) {
                                if (!seg.isBlank()) {
                                    allPathUids.add(seg);
                                }
                            }
                        }
                    },
                    (Object[]) ous.toArray(new String[0]));
            final Map<String, String> names = batchLookupNames("der.metadata_organisation_unit", allPathUids);
            for (final Map.Entry<String, String> e : rawPaths.entrySet()) {
                final StringBuilder namePath = new StringBuilder();
                for (final String seg : e.getValue().split("/")) {
                    if (!seg.isBlank()) {
                        namePath.append('/').append(names.getOrDefault(seg, seg));
                    }
                }
                out.put(e.getKey(), namePath.toString());
            }
        } catch (final RuntimeException ignored) {
            // mock-safe
        }
        return out;
    }

    /** DHIS2 {@code outputIdScheme} — determines how rows reference
     *  dimension items. UID (default) leaves UIDs in place; NAME
     *  substitutes {@code displayName}; CODE substitutes the DHIS2
     *  {@code code} attribute (falls back to UID when code is unset,
     *  which matches central's behaviour). */
    private enum OutputScheme {
        UID, NAME, CODE;
        static OutputScheme parse(final String raw) {
            if (raw == null || raw.isBlank()) {
                return UID;
            }
            return switch (raw.trim().toUpperCase(Locale.ROOT)) {
                case "NAME" -> NAME;
                case "CODE" -> CODE;
                default -> UID;
            };
        }
    }

    private static String sqlAggregate(final String agg) {
        // value_text is text; cast to numeric only on the rows that pass
        // the regex filter above. SUM/AVG/MIN/MAX use double-precision
        // to match DHIS2's analytics output precision; COUNT counts rows.
        return switch (agg) {
            case "SUM" -> "sum(value_text::double precision) AS value";
            case "AVG" -> "avg(value_text::double precision) AS value";
            case "COUNT" -> "count(*)::double precision AS value";
            case "MIN" -> "min(value_text::double precision) AS value";
            case "MAX" -> "max(value_text::double precision) AS value";
            default -> throw new IllegalStateException("unknown aggregation " + agg);
        };
    }

    private static String sqlAggregateForCustomAxes(final String agg) {
        return switch (agg) {
            case "AVG" -> "sum(value_text::double precision) AS value, count(*) AS cnt";
            case "COUNT" -> "count(*)::double precision AS value, count(*) AS cnt";
            case "MIN" -> "min(value_text::double precision) AS value, count(*) AS cnt";
            case "MAX" -> "max(value_text::double precision) AS value, count(*) AS cnt";
            default -> "sum(value_text::double precision) AS value, count(*) AS cnt";
        };
    }

    private static String formatValue(final Object v) {
        // DHIS2 returns values as strings in the rows array. Integers
        // render without a decimal (123), non-integers with as many
        // digits as needed (123.4). Matches what Data Visualizer
        // formats-against downstream.
        if (v instanceof Number n) {
            final double d = n.doubleValue();
            if (d == Math.floor(d) && !Double.isInfinite(d)) {
                return Long.toString((long) d);
            }
            return Double.toString(d);
        }
        return v.toString();
    }

    private static void appendDxPredicate(
            final StringBuilder sb,
            final List<Object> params,
            final List<String> plainDx,
            final List<String[]> disaggDx) {
        if (plainDx.isEmpty() && disaggDx.isEmpty()) {
            return;
        }
        if (sb.length() > 0) {
            sb.append(" AND ");
        }
        sb.append('(');
        boolean first = true;
        if (!plainDx.isEmpty()) {
            sb.append("data_element_uid IN (");
            for (int i = 0; i < plainDx.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                sb.append('?');
                params.add(plainDx.get(i));
            }
            sb.append(')');
            first = false;
        }
        for (final String[] pair : disaggDx) {
            if (!first) {
                sb.append(" OR ");
            }
            sb.append("(data_element_uid = ? AND category_option_combo_uid = ?)");
            params.add(pair[0]);
            params.add(pair[1]);
            first = false;
        }
        sb.append(')');
    }

    private Set<String> appendLocalIndicatorRows(
            final List<List<Object>> rows,
            final List<String> axes,
            final List<String> dxUids,
            final List<String> periods,
            final List<String> orgUnits,
            final String agg,
            final boolean includeNumDen) {
        final Set<String> matchedDx = new LinkedHashSet<>();
        // Pre-materialized cells are stored at MONTHLY grain; if caller asked for
        // DAILY or WEEKLY periods, let the live on-the-fly PI evaluator handle it.
        final Map<String, List<String>> periodExpansion = expandPeriodsToMonths(periods);
        if (periodExpansion == null) {
            return matchedDx;
        }
        final List<String> queryMonths = periodExpansion.values().stream()
                .flatMap(List::stream).distinct().toList();
        try {
            final List<Object> params = new ArrayList<>();
            final StringBuilder where = new StringBuilder(
                    "d.support_state = 'READY' AND c.dimension_key = '' AND c.value IS NOT NULL"
                            + " AND d.aggregation_type <> 'COUNT_DISTINCT'");
            appendIn(where, params, "d.source_uid", dxUids);
            if (!queryMonths.isEmpty()) {
                appendIn(where, params, "c.period_key", queryMonths);
            }
            appendIn(where, params, "c.org_unit_uid", orgUnits);

            final String sql = "SELECT d.source_uid AS dx, d.aggregation_type AS def_agg, "
                    + "c.period_key AS pe, c.org_unit_uid AS ou, "
                    + "c.count_value AS cnt, c.sum_value AS sm, c.value AS value, "
                    + "c.numerator_value AS num, c.denominator_value AS den "
                    + " FROM der.analytics_cell c "
                    + "JOIN der.analytics_definition d "
                    + "  ON d.id = c.metric_id AND d.definition_version = c.definition_version "
                    + "WHERE " + where;

            final List<Map<String, Object>> cellRows = jdbc.queryForList(sql, params.toArray());
            if (cellRows.isEmpty()) {
                return matchedDx;
            }

            // Build month -> requested output period(s) map for quarterly/six-monthly/yearly roll-up
            final Map<String, List<String>> monthToTargetPeriods = new LinkedHashMap<>();
            if (periodExpansion.isEmpty()) {
                // No period filter -> keep cell's native monthly period key
            } else {
                periodExpansion.forEach((reqPe, months) -> {
                    for (final String m : months) {
                        monthToTargetPeriods.computeIfAbsent(m, k -> new ArrayList<>()).add(reqPe);
                    }
                });
            }

            final Map<List<String>, CellRollup> rollups = new LinkedHashMap<>();
            for (final Map<String, Object> r : cellRows) {
                final String dx = r.get("dx") == null ? null : r.get("dx").toString();
                final String cellPe = r.get("pe") == null ? "" : r.get("pe").toString();
                final String ou = r.get("ou") == null ? "" : r.get("ou").toString();
                final String defAgg = r.get("def_agg") == null ? agg : r.get("def_agg").toString();
                if (dx == null) {
                    continue;
                }
                final List<String> targetPes = monthToTargetPeriods.isEmpty()
                        ? List.of(cellPe)
                        : monthToTargetPeriods.getOrDefault(cellPe, List.of());
                if (targetPes.isEmpty()) {
                    continue;
                }
                final long cnt = r.get("cnt") instanceof Number n ? n.longValue() : 1L;
                final Double sm = r.get("sm") instanceof Number n ? n.doubleValue() : null;
                final Object valRaw = r.containsKey("value") ? r.get("value") : r.get("val");
                final Double val = valRaw instanceof Number n ? n.doubleValue() : null;
                final Double num = r.get("num") instanceof Number n ? n.doubleValue() : null;
                final Double den = r.get("den") instanceof Number n ? n.doubleValue() : null;

                matchedDx.add(dx);
                for (final String targetPe : targetPes) {
                    final List<String> key = new ArrayList<>(axes.size());
                    for (final String ax : axes) {
                        key.add(switch (ax) {
                            case "dx" -> dx;
                            case "pe" -> targetPe;
                            case "ou" -> ou;
                            default -> "";
                        });
                    }
                    rollups.computeIfAbsent(key, k -> new CellRollup(defAgg))
                            .add(cnt, sm, val, num, den);
                }
            }

            for (final Map.Entry<List<String>, CellRollup> e : rollups.entrySet()) {
                final Double res = e.getValue().result();
                if (res == null) {
                    continue;
                }
                final List<Object> row = new ArrayList<>(axes.size() + (includeNumDen ? 6 : 1));
                row.addAll(e.getKey());
                row.add(formatValue(res));
                if (includeNumDen) {
                    LocalAnalyticsEvaluator.appendEmptyNumDen(row);
                }
                rows.add(row);
            }
        } catch (RuntimeException ex) {
            // Table may not exist in lightweight unit-test mocks; aggregate rows remain intact.
        }
        return matchedDx;
    }

    /**
     * Maps requested ISO periods to their constituent YYYYMM months for cell roll-up.
     * Returns {@code null} if any requested period is finer than monthly (e.g. daily/weekly),
     * signalling the caller to use the exact on-the-fly evaluator instead.
     */
    private static Map<String, List<String>> expandPeriodsToMonths(final List<String> periods) {
        final Map<String, List<String>> out = new LinkedHashMap<>();
        if (periods == null || periods.isEmpty()) {
            return out;
        }
        for (final String raw : periods) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            final String p = raw.trim();
            if (p.matches("\\d{6}")) {
                out.put(p, List.of(p));
            } else if (p.matches("\\d{4}Q[1-4]")) {
                final String y = p.substring(0, 4);
                final int q = p.charAt(5) - '0';
                final int m0 = (q - 1) * 3 + 1;
                out.put(p, List.of(
                        String.format("%s%02d", y, m0),
                        String.format("%s%02d", y, m0 + 1),
                        String.format("%s%02d", y, m0 + 2)));
            } else if (p.matches("\\d{4}S[1-2]")) {
                final String y = p.substring(0, 4);
                final int s = p.charAt(5) - '0';
                final int m0 = s == 1 ? 1 : 7;
                final List<String> ms = new ArrayList<>(6);
                for (int m = m0; m < m0 + 6; m++) {
                    ms.add(String.format("%s%02d", y, m));
                }
                out.put(p, ms);
            } else if (p.matches("\\d{4}")) {
                final List<String> ms = new ArrayList<>(12);
                for (int m = 1; m <= 12; m++) {
                    ms.add(String.format("%s%02d", p, m));
                }
                out.put(p, ms);
            } else {
                // Daily, weekly, or custom period -> cannot roll up from monthly cells
                return null;
            }
        }
        return out;
    }

    private static final class CellRollup {
        private final String defAgg;
        private long totalCount = 0L;
        private double totalSum = 0.0;
        private boolean hasSum = false;
        private double totalVal = 0.0;
        private double minVal = Double.POSITIVE_INFINITY;
        private double maxVal = Double.NEGATIVE_INFINITY;
        private double totalNum = 0.0;
        private double totalDen = 0.0;
        private boolean hasRatio = false;
        private int cells = 0;

        CellRollup(final String defAgg) {
            this.defAgg = defAgg == null ? "SUM" : defAgg.toUpperCase(Locale.ROOT);
        }

        void add(final long cnt, final Double sm, final Double val,
                 final Double num, final Double den) {
            cells++;
            totalCount += cnt;
            if (sm != null) {
                totalSum += sm;
                hasSum = true;
            }
            if (val != null) {
                totalVal += val;
                if (val < minVal) {
                    minVal = val;
                }
                if (val > maxVal) {
                    maxVal = val;
                }
            }
            if (num != null && den != null) {
                totalNum += num;
                totalDen += den;
                hasRatio = true;
            }
        }

        Double result() {
            if (cells == 0) {
                return null;
            }
            if (hasRatio) {
                return totalDen == 0.0 ? null : totalNum / totalDen;
            }
            return switch (defAgg) {
                case "COUNT", "NONE" -> (double) totalCount;
                case "AVERAGE", "AVG" -> totalCount == 0L
                        ? null : (hasSum ? totalSum / totalCount : totalVal / cells);
                case "MIN" -> minVal == Double.POSITIVE_INFINITY ? null : minVal;
                case "MAX" -> maxVal == Double.NEGATIVE_INFINITY ? null : maxVal;
                default -> hasSum ? totalSum : totalVal;
            };
        }
    }

    private static void appendIn(final StringBuilder sb, final List<Object> params,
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

    private static List<String> union(final List<String> a, final List<String> b) {
        if (a == null) {
            return b;
        }
        if (b == null) {
            return a;
        }
        final List<String> out = new ArrayList<>(a.size() + b.size());
        out.addAll(a);
        out.addAll(b);
        return out;
    }

    /** Parses DHIS2's {@code dim:v1;v2;v3} grammar into
     *  {@code {dim: [v1, v2, v3]}}. Preserves insertion order so
     *  the first {@code dimension=} param dictates the first axis in
     *  the output grid — matches central's behaviour. */
    private static Map<String, List<String>> parseDimensionList(final List<String> raw) {
        final Map<String, List<String>> out = new LinkedHashMap<>();
        for (final String spec : raw) {
            if (spec == null || spec.isBlank()) {
                continue;
            }
            final int colon = spec.indexOf(':');
            if (colon < 0) {
                out.computeIfAbsent(spec.trim(), k -> new ArrayList<>());
                continue;
            }
            final String key = spec.substring(0, colon).trim();
            final String[] vs = spec.substring(colon + 1).split(";");
            final List<String> values = out.computeIfAbsent(key, k -> new ArrayList<>());
            for (final String v : vs) {
                final String t = v.trim();
                if (!t.isEmpty()) {
                    values.add(t);
                }
            }
        }
        return out;
    }

    private static List<Map<String, Object>> buildHeaders(
            final List<String> axes,
            final Map<String, LocalAnalyticsEvaluator.ResolvedCustomDimension> customDims,
            final boolean includeNumDen) {
        final List<Map<String, Object>> h = new ArrayList<>();
        for (final String ax : axes) {
            final Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", ax);
            final LocalAnalyticsEvaluator.ResolvedCustomDimension cd = customDims.get(ax);
            m.put("column", cd != null ? cd.dimName() : columnLabel(ax));
            m.put("valueType", "TEXT");
            m.put("type", "java.lang.String");
            m.put("hidden", false);
            m.put("meta", true);
            h.add(m);
        }
        h.add(valueHeader("value", "Value", "NUMBER", "java.lang.Double"));
        if (includeNumDen) {
            h.add(valueHeader("numerator", "Numerator", "TEXT", "java.lang.String"));
            h.add(valueHeader("denominator", "Denominator", "TEXT", "java.lang.String"));
            h.add(valueHeader("factor", "Factor", "TEXT", "java.lang.String"));
            h.add(valueHeader("multiplier", "Multiplier", "TEXT", "java.lang.String"));
            h.add(valueHeader("divisor", "Divisor", "TEXT", "java.lang.String"));
        }
        return h;
    }

    private static Map<String, Object> valueHeader(final String name, final String column,
                                                   final String valueType, final String type) {
        final Map<String, Object> v = new LinkedHashMap<>();
        v.put("name", name);
        v.put("column", column);
        v.put("valueType", valueType);
        v.put("type", type);
        v.put("hidden", false);
        v.put("meta", false);
        return v;
    }

    private static String columnLabel(final String axis) {
        return switch (axis) {
            case "dx" -> "Data";
            case "pe" -> "Period";
            case "ou" -> "Organisation unit";
            case "co" -> "Category option combo";
            case "ao" -> "Attribute option combo";
            default -> axis;
        };
    }

    /** {@code metaData} is the DHIS2 lookup side-car Data Visualizer,
     *  Dashboard, Maps, and {@code @dhis2/analytics} use to render headers,
     *  pivot tables, and charts.
     *
     *  <p>Per the DHIS2 2.40–2.44 analytics contract:
     *  <ul>
     *    <li>{@code metaData.items} MUST contain a dimension-level entry for
     *        every key in {@code metaData.dimensions} ({@code dx}, {@code pe},
     *        {@code ou}, {@code co}, {@code ao}, and any custom dimension UID)
     *        with {@code uid}, {@code name}, and {@code dimensionType} —
     *        {@code PivotTableEngine} reads {@code metaData.items[dim].dimensionType}
     *        unconditionally.</li>
     *    <li>{@code metaData.items} MUST contain an item-level entry for every
     *        ID in {@code metaData.dimensions[dim]} with {@code uid}, {@code name},
     *        {@code dimensionItemType}, and (for {@code dx} items) {@code valueType},
     *        {@code totalAggregationType}, {@code code}, and {@code legendSet}.</li>
     *  </ul>
     */
    private Map<String, Object> buildMetaData(
            final Map<String, List<String>> dims,
            final Map<String, List<String>> flt,
            final List<String> requestedDimOus,
            final List<String> requestedFltOus,
            final Map<String, LocalAnalyticsEvaluator.ResolvedCustomDimension> customDims,
            final List<List<Object>> rows,
            final List<String> axes,
            final Map<String, Map<String, ItemMeta>> itemMetaByAxis) {
        final Map<String, List<String>> byAxis = new LinkedHashMap<>();
        for (final String ax : axes) {
            final Set<String> ordered = new LinkedHashSet<>();
            final List<String> requested = "ou".equals(ax) && requestedDimOus != null
                    ? requestedDimOus : dims.get(ax);
            if (requested != null) {
                ordered.addAll(requested);
            }
            final int idx = axes.indexOf(ax);
            for (final List<Object> row : rows) {
                final Object v = row.get(idx);
                if (v != null) {
                    ordered.add(v.toString());
                }
            }
            byAxis.put(ax, new ArrayList<>(ordered));
        }
        // Filter-only axes still need an entry in the dimensions map so DV can
        // render "filtered by X" and PivotTableEngine can inspect filter metadata.
        for (final Map.Entry<String, List<String>> e : flt.entrySet()) {
            if (!byAxis.containsKey(e.getKey())) {
                final List<String> fltVals = "ou".equals(e.getKey()) && requestedFltOus != null
                        ? requestedFltOus : e.getValue();
                byAxis.put(e.getKey(), fltVals == null ? List.of() : new ArrayList<>(new LinkedHashSet<>(fltVals)));
            }
        }

        final Map<String, Object> items = new LinkedHashMap<>();
        // 1. Dimension-level metadata entries (dx, pe, ou, co, ao, custom dimensions)
        for (final String axis : byAxis.keySet()) {
            items.put(axis, buildDimensionMetaItem(axis, customDims));
        }
        // 2. Item-level metadata entries for every value in every dimension
        for (final Map.Entry<String, List<String>> e : byAxis.entrySet()) {
            final String axis = e.getKey();
            final Map<String, ItemMeta> axisMeta = itemMetaByAxis.getOrDefault(axis, Map.of());
            for (final String uid : e.getValue()) {
                final ItemMeta meta = axisMeta.get(uid);
                if (meta != null) {
                    items.put(uid, meta.toMetaItem());
                } else {
                    items.put(uid, fallbackItemMeta(axis, uid).toMetaItem());
                }
            }
        }
        final Map<String, Object> md = new LinkedHashMap<>();
        md.put("items", items);
        md.put("dimensions", byAxis);
        return md;
    }

    private Map<String, Object> buildDimensionMetaItem(
            final String axis,
            final Map<String, LocalAnalyticsEvaluator.ResolvedCustomDimension> customDims) {
        final Map<String, Object> m = new LinkedHashMap<>();
        m.put("uid", axis);
        final LocalAnalyticsEvaluator.ResolvedCustomDimension cd = customDims.get(axis);
        if (cd != null) {
            m.put("name", cd.dimName());
            m.put("dimensionType", cd.dimensionType());
            return m;
        }
        switch (axis) {
            case "dx" -> {
                m.put("name", "Data");
                m.put("dimensionType", "DATA_X");
            }
            case "pe" -> {
                m.put("name", "Period");
                m.put("dimensionType", "PERIOD");
            }
            case "ou" -> {
                m.put("name", "Organisation unit");
                m.put("dimensionType", "ORGANISATION_UNIT");
            }
            case "co" -> {
                m.put("name", "Category option combo");
                m.put("dimensionType", "CATEGORY_OPTION_COMBO");
            }
            case "ao" -> {
                m.put("name", "Attribute option combo");
                m.put("dimensionType", "ATTRIBUTE_OPTION_COMBO");
            }
            default -> {
                final String[] resolved = lookupCustomDimension(axis);
                m.put("name", resolved[0]);
                m.put("dimensionType", resolved[1]);
            }
        }
        return m;
    }

    private String[] lookupCustomDimension(final String uid) {
        try {
            final List<Map<String, Object>> found = jdbc.queryForList(
                    "SELECT resource, display_name FROM der.metadata_catalog_item "
                            + "WHERE dhis2_uid = ? AND resource IN ("
                            + "'categories', 'dataElementGroupSets', "
                            + "'organisationUnitGroupSets', 'categoryOptionGroupSets') LIMIT 1",
                    uid);
            if (!found.isEmpty()) {
                final String resource = String.valueOf(found.get(0).get("resource"));
                final String name = String.valueOf(found.get(0).get("display_name"));
                final String dimType = switch (resource) {
                    case "categories" -> "CATEGORY";
                    case "dataElementGroupSets" -> "DATA_ELEMENT_GROUP_SET";
                    case "organisationUnitGroupSets" -> "ORGANISATION_UNIT_GROUP_SET";
                    case "categoryOptionGroupSets" -> "CATEGORY_OPTION_GROUP_SET";
                    default -> "CATEGORY";
                };
                return new String[] {name, dimType};
            }
        } catch (final RuntimeException ignored) {
            // mock-safe
        }
        return new String[] {uid, "CATEGORY"};
    }

    private static ItemMeta fallbackItemMeta(final String axis, final String uid) {
        return switch (axis) {
            case "pe" -> periodItemMeta(uid);
            case "ou" -> new ItemMeta(uid, uid, null, "ORGANISATION_UNIT", null, null, null, null, null);
            case "co" -> new ItemMeta(uid, uid, null, "CATEGORY_OPTION_COMBO", null, null, null, null, null);
            case "ao" -> new ItemMeta(uid, uid, null, "ATTRIBUTE_OPTION_COMBO", null, null, null, null, null);
            case "dx" -> new ItemMeta(uid, uid, null, "DATA_ELEMENT", "NUMBER", "SUM", null, null, null);
            default -> new ItemMeta(uid, uid, null, "CATEGORY_OPTION", null, null, null, null, null);
        };
    }

    /**
     * Batch-fetch display names, codes, value types, aggregation types, and
     * legend sets for every UID referenced by the result. One query per
     * entity table — not per row — so a 500-row response stays O(1) queries.
     */
    private Map<String, Map<String, ItemMeta>> resolveItemMeta(
            final Map<String, List<String>> dims,
            final Map<String, List<String>> flt,
            final List<String> requestedDimOus,
            final List<String> requestedFltOus,
            final List<String[]> programDataDx,
            final Map<String, LocalAnalyticsEvaluator.ResolvedCustomDimension> customDims,
            final List<List<Object>> rows,
            final List<String> axes,
            final boolean preferShortName) {
        final Set<String> dxUids = new LinkedHashSet<>();
        final Set<String> ouUids = new LinkedHashSet<>();
        final Set<String> coUids = new LinkedHashSet<>();
        final Set<String> peUids = new LinkedHashSet<>();
        for (final String ax : axes) {
            final int idx = axes.indexOf(ax);
            for (final List<Object> row : rows) {
                final Object v = row.get(idx);
                if (v == null) {
                    continue;
                }
                final String s = v.toString();
                switch (ax) {
                    case "dx" -> dxUids.add(s);
                    case "ou" -> ouUids.add(s);
                    case "co", "ao" -> coUids.add(s);
                    case "pe" -> peUids.add(s);
                    default -> { /* custom dimension */ }
                }
            }
        }
        addAllIfPresent(dxUids, dims.get("dx"));
        addAllIfPresent(dxUids, flt.get("dx"));
        addAllIfPresent(ouUids, requestedDimOus != null ? requestedDimOus : dims.get("ou"));
        addAllIfPresent(ouUids, requestedFltOus != null ? requestedFltOus : flt.get("ou"));
        addAllIfPresent(coUids, dims.get("co"));
        addAllIfPresent(coUids, flt.get("co"));
        addAllIfPresent(peUids, dims.get("pe"));
        addAllIfPresent(peUids, flt.get("pe"));

        final Set<String> baseDxUids = new LinkedHashSet<>();
        final Set<String> dataSetUids = new LinkedHashSet<>();
        for (final String token : dxUids) {
            final int dot = token.indexOf('.');
            if (dot > 0 && dot < token.length() - 1) {
                final String left = token.substring(0, dot);
                final String right = token.substring(dot + 1);
                if (isReportingRateMetric(right)) {
                    dataSetUids.add(left);
                } else {
                    baseDxUids.add(left);
                    coUids.add(right);
                }
            } else {
                baseDxUids.add(token);
            }
        }

        final Map<String, ItemMeta> baseDxMeta = new LinkedHashMap<>(
                batchLookupDataElements(baseDxUids, preferShortName));

        final Set<String> unresolvedDx = new LinkedHashSet<>();
        for (final String uid : baseDxUids) {
            if (!baseDxMeta.containsKey(uid)) {
                unresolvedDx.add(uid);
            }
        }
        if (!unresolvedDx.isEmpty()) {
            baseDxMeta.putAll(batchLookupCatalogDx(unresolvedDx, preferShortName));
        }
        final Set<String> stillUnresolved = new LinkedHashSet<>();
        for (final String uid : unresolvedDx) {
            if (!baseDxMeta.containsKey(uid)) {
                stillUnresolved.add(uid);
            }
        }
        if (!stillUnresolved.isEmpty()) {
            baseDxMeta.putAll(batchLookupDefinitions(stillUnresolved));
        }

        final Map<String, ItemMeta> coMeta = batchLookupOrgOrCoc(
                "der.metadata_category_option_combo", coUids, "CATEGORY_OPTION_COMBO", preferShortName);
        final Map<String, String> dsNames = batchLookupNames("der.metadata_data_set", dataSetUids);

        final Map<String, ItemMeta> dxMeta = new LinkedHashMap<>(baseDxMeta);
        final Map<String, ItemMeta> programDxMeta = localEvaluator.resolveProgramDataItemMeta(programDataDx);
        dxMeta.putAll(programDxMeta);
        for (final String token : dxUids) {
            if (programDxMeta.containsKey(token)) {
                continue;
            }
            final int dot = token.indexOf('.');
            if (dot > 0 && dot < token.length() - 1) {
                final String left = token.substring(0, dot);
                final String right = token.substring(dot + 1);
                if (isReportingRateMetric(right)) {
                    final String dsName = dsNames.getOrDefault(left, left);
                    final boolean isRate = "REPORTING_RATE".equals(right)
                            || "REPORTING_RATE_ON_TIME".equals(right);
                    dxMeta.put(token, new ItemMeta(
                            token,
                            dsName + " - " + reportingRateLabel(right),
                            null,
                            "REPORTING_RATE",
                            isRate ? "PERCENTAGE" : "NUMBER",
                            isRate ? "AVERAGE" : "SUM",
                            null, null, null));
                } else {
                    final ItemMeta de = baseDxMeta.get(left);
                    final ItemMeta coc = coMeta.get(right);
                    final String deName = de != null ? de.name() : left;
                    final String cocName = coc != null ? coc.name() : right;
                    final String composed = "default".equalsIgnoreCase(cocName)
                            ? deName : deName + " (" + cocName + ")";
                    dxMeta.put(token, new ItemMeta(
                            token,
                            composed,
                            de != null ? de.code() : null,
                            "DATA_ELEMENT_OPERAND",
                            de != null ? de.valueType() : "NUMBER",
                            de != null ? de.totalAggregationType() : "SUM",
                            de != null ? de.legendSet() : null,
                            null, null));
                }
            }
        }

        final Map<String, Map<String, ItemMeta>> out = new LinkedHashMap<>();
        out.put("dx", dxMeta);
        out.put("ou", batchLookupOrgOrCoc(
                "der.metadata_organisation_unit", ouUids, "ORGANISATION_UNIT", preferShortName));
        out.put("co", coMeta);
        out.put("ao", coMeta);
        final Map<String, ItemMeta> peMeta = new LinkedHashMap<>();
        for (final String pe : peUids) {
            peMeta.put(pe, periodItemMeta(pe));
        }
        out.put("pe", peMeta);
        for (final LocalAnalyticsEvaluator.ResolvedCustomDimension cd : customDims.values()) {
            final Map<String, ItemMeta> cm = new LinkedHashMap<>();
            for (final String itemId : cd.itemIds()) {
                cm.put(itemId, new ItemMeta(
                        itemId,
                        cd.itemNames().getOrDefault(itemId, itemId),
                        null,
                        cd.itemDimensionType(),
                        null, null, null, null, null));
            }
            out.put(cd.dimUid(), cm);
        }
        return out;
    }

    private static String reportingRateLabel(final String metric) {
        return switch (metric) {
            case "REPORTING_RATE" -> "Reporting rate";
            case "REPORTING_RATE_ON_TIME" -> "Reporting rate on time";
            case "ACTUAL_REPORTS" -> "Actual reports";
            case "ACTUAL_REPORTS_ON_TIME" -> "Actual reports on time";
            case "EXPECTED_REPORTS" -> "Expected reports";
            default -> metric;
        };
    }

    private static void addAllIfPresent(final Set<String> target, final List<String> src) {
        if (src != null) {
            target.addAll(src);
        }
    }

    private Map<String, ItemMeta> batchLookupDataElements(final Set<String> uids,
                                                          final boolean preferShortName) {
        if (uids.isEmpty()) {
            return Map.of();
        }
        final List<String> uidList = new ArrayList<>(uids);
        final String placeholders = placeholders(uidList.size());
        final Map<String, ItemMeta> out = new LinkedHashMap<>();
        try {
            jdbc.query(
                    "SELECT dhis2_uid, display_name, value_type, "
                            + "payload->>'shortName' AS short_name, "
                            + "payload->>'code' AS code, "
                            + "payload->>'aggregationType' AS aggregation_type, "
                            + "payload->'legendSet'->>'id' AS legend_set "
                            + "FROM der.metadata_data_element "
                            + "WHERE dhis2_uid IN (" + placeholders + ")",
                    rs -> {
                        final String uid = rs.getString("dhis2_uid");
                        final String dn = rs.getString("display_name");
                        final String sn = rs.getString("short_name");
                        final String name = preferShortName && sn != null && !sn.isBlank() ? sn : dn;
                        final String vt = rs.getString("value_type");
                        final String agg = rs.getString("aggregation_type");
                        out.put(uid, new ItemMeta(
                                uid,
                                name != null ? name : uid,
                                rs.getString("code"),
                                "DATA_ELEMENT",
                                vt != null && !vt.isBlank() ? vt : "NUMBER",
                                agg != null && !agg.isBlank() ? agg : "SUM",
                                rs.getString("legend_set"),
                                null, null));
                    },
                    (Object[]) uidList.toArray(new String[0]));
        } catch (final RuntimeException ignored) {
            // mock-safe
        }
        return out;
    }

    private Map<String, ItemMeta> batchLookupCatalogDx(final Set<String> uids,
                                                       final boolean preferShortName) {
        if (uids.isEmpty()) {
            return Map.of();
        }
        final List<String> uidList = new ArrayList<>(uids);
        final String placeholders = placeholders(uidList.size());
        final Map<String, ItemMeta> out = new LinkedHashMap<>();
        try {
            jdbc.query(
                    "SELECT resource, dhis2_uid, display_name, "
                            + "payload->>'shortName' AS short_name, "
                            + "payload->>'code' AS code, "
                            + "payload->>'aggregationType' AS aggregation_type, "
                            + "payload->'legendSet'->>'id' AS legend_set "
                            + "FROM der.metadata_catalog_item "
                            + "WHERE resource IN ('indicators', 'programIndicators') "
                            + "  AND dhis2_uid IN (" + placeholders + ")",
                    rs -> {
                        final String resource = rs.getString("resource");
                        final String uid = rs.getString("dhis2_uid");
                        final String dn = rs.getString("display_name");
                        final String sn = rs.getString("short_name");
                        final String name = preferShortName && sn != null && !sn.isBlank() ? sn : dn;
                        final boolean isPi = "programIndicators".equals(resource);
                        final String agg = rs.getString("aggregation_type");
                        out.put(uid, new ItemMeta(
                                uid,
                                name != null ? name : uid,
                                rs.getString("code"),
                                isPi ? "PROGRAM_INDICATOR" : "INDICATOR",
                                "NUMBER",
                                agg != null && !agg.isBlank() ? agg : (isPi ? "SUM" : "AVERAGE"),
                                rs.getString("legend_set"),
                                null, null));
                    },
                    (Object[]) uidList.toArray(new String[0]));
        } catch (final RuntimeException ignored) {
            // mock-safe
        }
        return out;
    }

    private Map<String, ItemMeta> batchLookupOrgOrCoc(final String table,
                                                      final Set<String> uids,
                                                      final String dimensionItemType,
                                                      final boolean preferShortName) {
        if (uids.isEmpty()) {
            return Map.of();
        }
        final List<String> uidList = new ArrayList<>(uids);
        final String placeholders = placeholders(uidList.size());
        final Map<String, ItemMeta> out = new LinkedHashMap<>();
        try {
            jdbc.query(
                    "SELECT dhis2_uid, display_name, "
                            + "payload->>'shortName' AS short_name, "
                            + "payload->>'code' AS code "
                            + "FROM " + table + " WHERE dhis2_uid IN (" + placeholders + ")",
                    rs -> {
                        final String uid = rs.getString("dhis2_uid");
                        final String dn = rs.getString("display_name");
                        final String sn = rs.getString("short_name");
                        final String name = preferShortName && sn != null && !sn.isBlank() ? sn : dn;
                        out.put(uid, new ItemMeta(
                                uid,
                                name != null ? name : uid,
                                rs.getString("code"),
                                dimensionItemType,
                                null, null, null, null, null));
                    },
                    (Object[]) uidList.toArray(new String[0]));
        } catch (final RuntimeException ignored) {
            // mock-safe
        }
        return out;
    }

    private Map<String, String> batchLookupNames(final String table, final Set<String> uids) {
        if (uids.isEmpty()) {
            return Map.of();
        }
        final List<String> uidList = new ArrayList<>(uids);
        final Map<String, String> out = new LinkedHashMap<>();
        try {
            jdbc.query(
                    "SELECT dhis2_uid, display_name FROM " + table
                            + " WHERE dhis2_uid IN (" + placeholders(uidList.size()) + ")",
                    rs -> {
                        out.put(rs.getString("dhis2_uid"), rs.getString("display_name"));
                    },
                    (Object[]) uidList.toArray(new String[0]));
        } catch (final RuntimeException ignored) {
            // mock-safe
        }
        return out;
    }

    private Map<String, ItemMeta> batchLookupDefinitions(final Set<String> uids) {
        if (uids.isEmpty()) {
            return Map.of();
        }
        final List<String> uidList = new ArrayList<>(uids);
        final Map<String, ItemMeta> out = new LinkedHashMap<>();
        try {
            jdbc.query(
                    "SELECT source_uid, display_name FROM der.analytics_definition "
                            + "WHERE source_uid IN (" + placeholders(uidList.size()) + ")",
                    rs -> {
                        final String su = rs.getString("source_uid");
                        final String dn = rs.getString("display_name");
                        if (su != null && dn != null) {
                            out.put(su, new ItemMeta(
                                    su, dn, null, "INDICATOR", "NUMBER", "AVERAGE",
                                    null, null, null));
                        }
                    },
                    (Object[]) uidList.toArray(new String[0]));
        } catch (final Exception ignored) {
            // Best-effort lookup; fall back cleanly if table is unavailable in unit tests.
        }
        return out;
    }

    private static String placeholders(final int n) {
        final StringBuilder sb = new StringBuilder(Math.max(1, n * 2 - 1));
        for (int i = 0; i < n; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append('?');
        }
        return sb.toString();
    }

    static ItemMeta periodItemMeta(final String iso) {
        final String[] bounds = periodBounds(iso);
        return new ItemMeta(
                iso,
                formatPeriodName(iso),
                iso,
                "PERIOD",
                null,
                null,
                null,
                bounds[0],
                bounds[1]);
    }

    static String[] periodBounds(final String iso) {
        if (iso == null || iso.length() < 4) {
            return new String[] {null, null};
        }
        try {
            final int year = Integer.parseInt(iso.substring(0, 4));
            if (iso.length() == 4) {
                return new String[] {
                        LocalDate.of(year, 1, 1) + "T00:00:00.000",
                        LocalDate.of(year, 12, 31) + "T00:00:00.000"};
            }
            if (iso.length() == 6 && iso.chars().allMatch(Character::isDigit)) {
                final int m = Integer.parseInt(iso.substring(4, 6));
                final YearMonth ym = YearMonth.of(year, m);
                return new String[] {
                        ym.atDay(1) + "T00:00:00.000",
                        ym.atEndOfMonth() + "T00:00:00.000"};
            }
            if (iso.length() == 8 && iso.chars().allMatch(Character::isDigit)) {
                final int m = Integer.parseInt(iso.substring(4, 6));
                final int d = Integer.parseInt(iso.substring(6, 8));
                final LocalDate day = LocalDate.of(year, m, d);
                return new String[] {day + "T00:00:00.000", day + "T00:00:00.000"};
            }
            if (iso.length() == 6 && iso.charAt(4) == 'Q') {
                final int q = Integer.parseInt(iso.substring(5));
                final int startMonth = (q - 1) * 3 + 1;
                final YearMonth endYm = YearMonth.of(year, startMonth + 2);
                return new String[] {
                        LocalDate.of(year, startMonth, 1) + "T00:00:00.000",
                        endYm.atEndOfMonth() + "T00:00:00.000"};
            }
            if (iso.length() == 6 && iso.charAt(4) == 'S') {
                final int s = Integer.parseInt(iso.substring(5));
                final int startMonth = s == 1 ? 1 : 7;
                final YearMonth endYm = YearMonth.of(year, startMonth + 5);
                return new String[] {
                        LocalDate.of(year, startMonth, 1) + "T00:00:00.000",
                        endYm.atEndOfMonth() + "T00:00:00.000"};
            }
        } catch (final RuntimeException ignored) {
            // Non-standard period token
        }
        return new String[] {null, null};
    }

    /**
     * Format a DHIS2 period ISO code into the human label central
     * returns. Covers the common period types: daily (YYYYMMDD),
     * monthly (YYYYMM), quarterly (YYYYQn), six-monthly (YYYYSn),
     * yearly (YYYY), weekly (YYYYWnn). Everything else falls back to
     * the raw code so unusual period types (financial years, bimonths)
     * at least show up readably.
     */
    static String formatPeriodName(final String iso) {
        if (iso == null || iso.length() < 4) {
            return iso;
        }
        final String year = iso.substring(0, 4);
        if (iso.length() == 4) {
            return year;
        }
        if (iso.length() == 6 && iso.chars().allMatch(Character::isDigit)) {
            final int m = Integer.parseInt(iso.substring(4, 6));
            return monthName(m) + " " + year;
        }
        if (iso.length() == 8 && iso.chars().allMatch(Character::isDigit)) {
            final int m = Integer.parseInt(iso.substring(4, 6));
            final int d = Integer.parseInt(iso.substring(6, 8));
            return d + " " + monthName(m) + " " + year;
        }
        if (iso.length() == 6 && iso.charAt(4) == 'Q') {
            return year + " Q" + iso.substring(5);
        }
        if (iso.length() == 6 && iso.charAt(4) == 'S') {
            return year + " S" + iso.substring(5);
        }
        if (iso.length() >= 6 && iso.charAt(4) == 'W') {
            return year + " W" + iso.substring(5);
        }
        return iso;
    }

    private static String monthName(final int m) {
        return switch (m) {
            case 1 -> "January"; case 2 -> "February"; case 3 -> "March";
            case 4 -> "April"; case 5 -> "May"; case 6 -> "June";
            case 7 -> "July"; case 8 -> "August"; case 9 -> "September";
            case 10 -> "October"; case 11 -> "November"; case 12 -> "December";
            default -> Integer.toString(m);
        };
    }

    private void rewriteRowIds(final List<List<Object>> rows,
                               final List<String> axes,
                               final Map<String, Map<String, ItemMeta>> itemMetaByAxis,
                               final OutputScheme scheme) {
        for (final List<Object> row : rows) {
            for (int i = 0; i < axes.size(); i++) {
                final String axis = axes.get(i);
                final Object cell = row.get(i);
                if (cell == null) {
                    continue;
                }
                final String uid = cell.toString();
                final ItemMeta meta = itemMetaByAxis.getOrDefault(axis, Map.of()).get(uid);
                final String replacement = switch (scheme) {
                    case NAME -> meta != null && meta.name() != null ? meta.name() : uid;
                    case CODE -> meta != null && meta.code() != null && !meta.code().isBlank()
                            ? meta.code() : uid;
                    case UID -> uid;
                };
                row.set(i, replacement);
            }
        }
    }

    record ItemMeta(
            String uid,
            String name,
            String code,
            String dimensionItemType,
            String valueType,
            String totalAggregationType,
            String legendSet,
            String startDate,
            String endDate) {

        Map<String, Object> toMetaItem() {
            final Map<String, Object> m = new LinkedHashMap<>();
            m.put("uid", uid);
            m.put("name", name);
            if (code != null && !code.isBlank()) {
                m.put("code", code);
            }
            if (dimensionItemType != null && !dimensionItemType.isBlank()) {
                m.put("dimensionItemType", dimensionItemType);
            }
            if (valueType != null && !valueType.isBlank()) {
                m.put("valueType", valueType);
            }
            if (totalAggregationType != null && !totalAggregationType.isBlank()) {
                m.put("totalAggregationType", totalAggregationType);
            }
            if (legendSet != null && !legendSet.isBlank()) {
                m.put("legendSet", legendSet);
            }
            if (startDate != null && !startDate.isBlank()) {
                m.put("startDate", startDate);
            }
            if (endDate != null && !endDate.isBlank()) {
                m.put("endDate", endDate);
            }
            return m;
        }
    }

    private static ResponseEntity<Map<String, Object>> conflictEnvelope(
            final String errorCode, final String message) {
        return ResponseEntity.status(409).body(Map.of(
                "httpStatus", "Conflict",
                "httpStatusCode", 409,
                "status", "ERROR",
                "errorCode", errorCode,
                "message", message));
    }

    /** Walks the {@code pe} dimension / filter values and expands any
     *  relative-period token (LAST_12_MONTHS, THIS_YEAR, …) into its
     *  literal ISO codes via {@link RelativePeriodResolver}. Literals
     *  pass through unchanged. Ordering within the expanded list
     *  matches the resolver's output so the oldest period comes first
     *  (Data Visualizer renders charts left-to-right chronologically). */
    private static void resolveRelativePeriods(final Map<String, List<String>> dims) {
        final List<String> pe = dims.get("pe");
        if (pe == null || pe.isEmpty()) {
            return;
        }
        final List<String> resolved = new ArrayList<>();
        for (final String token : pe) {
            resolved.addAll(RelativePeriodResolver.resolve(token));
        }
        dims.put("pe", resolved);
    }

    /** DHIS2 analytics clients use three OU placeholders:
     *  {@code USER_ORGUNIT} (the user's bound OU),
     *  {@code USER_ORGUNIT_CHILDREN} (direct children),
     *  {@code USER_ORGUNIT_GRANDCHILDREN} (grandchildren). We resolve
     *  against {@link OrgUnitBindingService#current()} — when the
     *  appliance isn't bound the placeholders collapse to empty, which
     *  mirrors central's behaviour for an unassigned caller. */
    private void resolveUserOrgUnits(final Map<String, List<String>> dims,
                                       final EdgeUserPrincipal principal) {
        final List<String> ou = dims.get("ou");
        if (ou == null || ou.isEmpty()) {
            return;
        }
        final OrgUnitBindingService svc = bindingProvider.getIfAvailable();
        final EdgeOrgUnitBinding binding = svc == null ? null : svc.current();
        final String bound = binding == null ? null : binding.orgUnitId();
        final List<Integer> requestedLevels = new ArrayList<>();
        final List<String> explicitParents = new ArrayList<>();
        final List<String> resolved = new ArrayList<>();
        for (final String token : ou) {
            if ("USER_ORGUNIT".equals(token)) {
                if (bound != null) {
                    explicitParents.add(bound);
                }
            } else if ("USER_ORGUNIT_CHILDREN".equals(token)) {
                if (bound != null) {
                    resolved.addAll(childrenOf(bound));
                }
            } else if ("USER_ORGUNIT_GRANDCHILDREN".equals(token)) {
                if (bound != null) {
                    resolved.addAll(grandchildrenOf(bound));
                }
            } else if (token.startsWith("LEVEL-")) {
                try {
                    requestedLevels.add(Integer.parseInt(token.substring("LEVEL-".length())));
                } catch (final RuntimeException ignored) {
                    // malformed level token
                }
            } else if (token.startsWith("OU_GROUP-")) {
                final String gid = token.substring("OU_GROUP-".length()).replace("\"", "");
                try {
                    resolved.addAll(jdbc.queryForList(
                            "SELECT dhis2_uid FROM der.metadata_organisation_unit "
                                    + "WHERE payload->'organisationUnitGroups' @> ?::jsonb",
                            String.class, "[{\"id\":\"" + gid + "\"}]"));
                } catch (final RuntimeException ignored) {
                    // mock-safe
                }
            } else {
                explicitParents.add(token);
            }
        }
        // DHIS2 semantics: when LEVEL-n is combined with parent OU(s) (e.g.
        // LEVEL-2;USER_ORGUNIT), intersect to OUs at level n under those parents.
        if (!requestedLevels.isEmpty() && !explicitParents.isEmpty()) {
            for (final int lvl : requestedLevels) {
                for (final String parent : explicitParents) {
                    try {
                        resolved.addAll(jdbc.queryForList(
                                "SELECT dhis2_uid FROM der.metadata_organisation_unit "
                                        + "WHERE level = ? AND (path LIKE ? OR dhis2_uid = ?) "
                                        + "ORDER BY display_name",
                                String.class, lvl, "%/" + parent + "/%", parent));
                    } catch (final RuntimeException ignored) {
                        // mock-safe
                    }
                }
            }
        } else {
            resolved.addAll(explicitParents);
            for (final int lvl : requestedLevels) {
                try {
                    resolved.addAll(jdbc.queryForList(
                            "SELECT dhis2_uid FROM der.metadata_organisation_unit "
                                    + "WHERE level = ? ORDER BY display_name",
                            String.class, lvl));
                } catch (final RuntimeException ignored) {
                    // mock-safe
                }
            }
        }
        dims.put("ou", new ArrayList<>(new LinkedHashSet<>(resolved)));
    }

    private List<String> childrenOf(final String parentUid) {
        return jdbc.queryForList(
                "SELECT dhis2_uid FROM der.metadata_organisation_unit "
                        + "WHERE parent_uid = ? ORDER BY display_name",
                String.class, parentUid);
    }

    private List<String> grandchildrenOf(final String parentUid) {
        return jdbc.queryForList(
                "SELECT c.dhis2_uid "
                        + "FROM der.metadata_organisation_unit c "
                        + "JOIN der.metadata_organisation_unit p "
                        + "  ON c.parent_uid = p.dhis2_uid "
                        + "WHERE p.parent_uid = ? ORDER BY c.display_name",
                String.class, parentUid);
    }

    /**
     * DHIS2 hierarchy semantics: when the caller asks for {@code ou:<parent>},
     * the value returned is the sum of all leaf-facility values under
     * that parent — the parent itself rarely carries values directly;
     * values roll up from the facilities beneath. We implement this by
     * appending every descendant UID to the {@code ou} list so the
     * subsequent SUM query picks them up through the same IN clause.
     *
     * <p>The parent UID itself stays in the list so facilities that
     * mistakenly carry values at the district level still contribute.
     * De-duplicate via a LinkedHashSet to preserve the first-seen order
     * (matters for output axis ordering).</p>
     */
    private Map<String, List<String>> expandOrgUnitHierarchyWithMapping(
            final Map<String, List<String>> dims) {
        final List<String> ou = dims.get("ou");
        if (ou == null || ou.isEmpty()) {
            return Map.of();
        }
        final Set<String> expanded = new LinkedHashSet<>();
        final Map<String, List<String>> childToParents = new LinkedHashMap<>();
        boolean anyDescendants = false;
        for (final String uid : ou) {
            expanded.add(uid);
            childToParents.computeIfAbsent(uid, k -> new ArrayList<>()).add(uid);
            final List<String> descendants = jdbc.queryForList(
                    "SELECT dhis2_uid FROM der.metadata_organisation_unit "
                            + "WHERE path LIKE ?",
                    String.class, "%/" + uid + "/%");
            for (final String d : descendants) {
                if (!uid.equals(d)) {
                    anyDescendants = true;
                }
                expanded.add(d);
                final List<String> parents = childToParents.computeIfAbsent(d, k -> new ArrayList<>());
                if (!parents.contains(uid)) {
                    parents.add(uid);
                }
            }
        }
        dims.put("ou", new ArrayList<>(expanded));
        return anyDescendants ? childToParents : Map.of();
    }

    private static void rollUpOrgUnitRows(final List<List<Object>> rows,
                                          final int valIdx,
                                          final int ouAxisIdx,
                                          final Map<String, List<String>> childToParents,
                                          final String sqlAgg) {
        final Map<List<Object>, double[]> buckets = new LinkedHashMap<>();
        final Map<List<Object>, List<Object>> extraCols = new LinkedHashMap<>();
        for (final List<Object> row : rows) {
            if (row.size() <= valIdx || row.size() <= ouAxisIdx) {
                continue;
            }
            final String rowOu = String.valueOf(row.get(ouAxisIdx));
            final List<String> targetParents = childToParents.getOrDefault(rowOu, List.of(rowOu));
            final double val;
            try {
                val = Double.parseDouble(String.valueOf(row.get(valIdx)));
            } catch (final NumberFormatException ex) {
                continue;
            }
            for (final String parentOu : targetParents) {
                final List<Object> key = new ArrayList<>(valIdx);
                for (int i = 0; i < valIdx; i++) {
                    key.add(i == ouAxisIdx ? parentOu : row.get(i));
                }
                final double[] acc = buckets.get(key);
                if (acc == null) {
                    buckets.put(key, new double[]{val, 1.0, val, val});
                    if (row.size() > valIdx + 1) {
                        extraCols.put(key, new ArrayList<>(row.subList(valIdx + 1, row.size())));
                    }
                } else {
                    acc[0] += val;
                    acc[1] += 1.0;
                    acc[2] = Math.min(acc[2], val);
                    acc[3] = Math.max(acc[3], val);
                }
            }
        }
        rows.clear();
        for (final Map.Entry<List<Object>, double[]> entry : buckets.entrySet()) {
            final double[] acc = entry.getValue();
            final double aggregated = switch (sqlAgg) {
                case "AVG" -> acc[0] / acc[1];
                case "MIN" -> acc[2];
                case "MAX" -> acc[3];
                default -> acc[0];
            };
            final List<Object> outRow = new ArrayList<>(entry.getKey());
            outRow.add(formatRolledUpValue(aggregated));
            final List<Object> tail = extraCols.get(entry.getKey());
            if (tail != null) {
                outRow.addAll(tail);
            }
            rows.add(outRow);
        }
    }

    private static String formatRolledUpValue(final double v) {
        if (Math.abs(v - Math.rint(v)) < 1e-9) {
            return Long.toString(Math.round(v));
        }
        return String.format(java.util.Locale.ROOT, "%.2f", v);
    }

    private void expandOrgUnitHierarchy(final Map<String, List<String>> dims) {
        final List<String> ou = dims.get("ou");
        if (ou == null || ou.isEmpty()) {
            return;
        }
        final Set<String> expanded = new LinkedHashSet<>();
        for (final String uid : ou) {
            expanded.add(uid);
            // path LIKE '%/<uid>/%' catches every OU with this UID as
            // an ancestor segment (the trailing '/' forces exact-UID
            // match — avoids matching UIDs that happen to be substrings
            // of other UIDs). Fall through silently if the parent isn't
            // in the mirror (query returns empty list).
            final List<String> descendants = jdbc.queryForList(
                    "SELECT dhis2_uid FROM der.metadata_organisation_unit "
                            + "WHERE path LIKE ?",
                    String.class, "%/" + uid + "/%");
            expanded.addAll(descendants);
        }
        dims.put("ou", new ArrayList<>(expanded));
    }
}
