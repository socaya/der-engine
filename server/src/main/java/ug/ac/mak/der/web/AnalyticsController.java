package ug.ac.mak.der.web;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ug.ac.mak.der.analytics.AnalyticsService;
import ug.ac.mak.der.analytics.FacilitySummaryRow;

/** ADR-0020 analytics REST surface. Reads any-auth; refresh/settings ADMIN. */
@RestController
@RequestMapping(path = "/edge-api/v1/analytics", produces = MediaType.APPLICATION_JSON_VALUE)
public class AnalyticsController {

    private static final String SETTINGS_KEY = "analytics.engine.settings";

    private static final List<Map<String, String>> STANDARD_ENDPOINTS = List.of(
            Map.of("endpoint", "/api/analytics",
                    "domain", "Aggregate datasets, indicators & program indicators",
                    "scope", "Local DER"),
            Map.of("endpoint", "/api/analytics/events/aggregate/{program}",
                    "domain", "Single-event & stage-event aggregates",
                    "scope", "Local DER"),
            Map.of("endpoint", "/api/analytics/events/query/{program}",
                    "domain", "Event line-list queries",
                    "scope", "Local DER"),
            Map.of("endpoint", "/api/analytics/enrollments/aggregate/{program}",
                    "domain", "Tracker enrollment aggregates",
                    "scope", "Local DER"),
            Map.of("endpoint", "/api/analytics/enrollments/query/{program}",
                    "domain", "Tracker enrollment line-list queries",
                    "scope", "Local DER")
    );

    private final AnalyticsService svc;
    private JdbcTemplate jdbc;
    private ObjectMapper mapper;

    public AnalyticsController(final AnalyticsService svc) {
        this.svc = Objects.requireNonNull(svc, "svc");
    }

    @Autowired(required = false)
    public void setJdbc(final JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Autowired(required = false)
    public void setMapper(final ObjectMapper mapper) {
        this.mapper = mapper;
    }

    @GetMapping("/summary")
    public ResponseEntity<Map<String, Object>> summary(
            @RequestParam(name = "orgUnit", required = false) final String orgUnit,
            @RequestParam(name = "kind", required = false) final String kind) {
        final FacilitySummaryRow.Kind parsed = parseKind(kind);
        final List<FacilitySummaryRow> rows = svc.summary(orgUnit, parsed);
        final Instant refreshed = svc.lastRefreshedAt();
        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("rows", rows.stream().map(AnalyticsController::toJson).toList());
        body.put("lastRefreshedAt", refreshed == null ? null : refreshed.toString());
        return ResponseEntity.ok(body);
    }

    /**
     * Processed local facility data broken down by Data Element, Disaggregation
     * Dimension (Category Option Combo for Aggregate; Program/Stage for Event),
     * Period, and Domain — replacing raw repeated OrgUnit UIDs since DER Server
     * is bound to a single facility.
     */
    @GetMapping("/processed")
    public ResponseEntity<Map<String, Object>> processed(
            @RequestParam(name = "kind", required = false) final String kind,
            @RequestParam(name = "limit", defaultValue = "500") final int limit) {
        final int capped = Math.max(1, Math.min(2000, limit));
        final FacilitySummaryRow.Kind parsedKind = parseKind(kind);
        final List<Map<String, Object>> rows = new ArrayList<>();
        String orgUnitId = null;
        String orgUnitName = null;

        if (jdbc != null) {
            try {
                final List<Map<String, Object>> bound = jdbc.queryForList(
                        "SELECT o.dhis2_uid, o.display_name "
                      + "FROM der.metadata_organisation_unit o "
                      + "WHERE o.dhis2_uid IN ("
                      + "  SELECT DISTINCT org_unit_id FROM der.analytics_facility_summary LIMIT 1"
                      + ") LIMIT 1");
                if (!bound.isEmpty()) {
                    orgUnitId = String.valueOf(bound.get(0).get("dhis2_uid"));
                    final Object dn = bound.get(0).get("display_name");
                    orgUnitName = dn != null ? dn.toString() : orgUnitId;
                }
            } catch (Exception ignored) {
                // Best-effort bound orgUnit label lookup.
            }

            if (parsedKind == null || parsedKind == FacilitySummaryRow.Kind.AGGREGATE) {
                final String aggSql =
                        "SELECT v.data_element_uid, "
                      + "       COALESCE(de.display_name, v.data_element_uid) AS de_name, "
                      + "       v.category_option_combo_uid, "
                      + "       COALESCE(coc.display_name, v.category_option_combo_uid) AS coc_name, "
                      + "       v.attribute_option_combo_uid, "
                      + "       COALESCE(aoc.display_name, '') AS aoc_name, "
                      + "       v.period_iso AS period, "
                      + "       COUNT(*)::bigint AS records, "
                      + "       SUM(CASE WHEN v.value_text ~ '^-?[0-9]+(\\.[0-9]+)?$' "
                      + "                THEN v.value_text::double precision ELSE NULL END) AS numeric_sum, "
                      + "       MAX(v.submitted_at) AS last_updated_at "
                      + "FROM der.aggregate_data_value v "
                      + "LEFT JOIN der.metadata_data_element de ON de.dhis2_uid = v.data_element_uid "
                      + "LEFT JOIN der.metadata_category_option_combo coc "
                      + "       ON coc.dhis2_uid = v.category_option_combo_uid "
                      + "LEFT JOIN der.metadata_category_option_combo aoc "
                      + "       ON aoc.dhis2_uid = v.attribute_option_combo_uid "
                      + "GROUP BY v.data_element_uid, de.display_name, "
                      + "         v.category_option_combo_uid, coc.display_name, "
                      + "         v.attribute_option_combo_uid, aoc.display_name, v.period_iso "
                      + "ORDER BY v.period_iso DESC, de_name ASC, coc_name ASC "
                      + "LIMIT ?";
                for (final Map<String, Object> r : jdbc.queryForList(aggSql, capped)) {
                    final String deUid = String.valueOf(r.get("data_element_uid"));
                    final String cocUid = r.get("category_option_combo_uid") == null
                            ? "" : String.valueOf(r.get("category_option_combo_uid"));
                    final String cocName = r.get("coc_name") == null
                            ? "default" : String.valueOf(r.get("coc_name"));
                    final String aocName = r.get("aoc_name") == null
                            ? "" : String.valueOf(r.get("aoc_name"));
                    final boolean hasNonDefaultAoc = !aocName.isBlank()
                            && !"default".equalsIgnoreCase(aocName);
                    final String disaggLabel = hasNonDefaultAoc
                            ? cocName + " · " + aocName : cocName;
                    final String dxToken = !cocUid.isBlank()
                            && !"HllvX50cXC0".equals(cocUid)
                            && !"default".equalsIgnoreCase(cocName)
                            ? deUid + "." + cocUid : deUid;

                    final Map<String, Object> item = new LinkedHashMap<>();
                    item.put("dataElementUid", deUid);
                    item.put("dataElementName", String.valueOf(r.get("de_name")));
                    item.put("disaggregationUid", cocUid);
                    item.put("disaggregationName", disaggLabel);
                    item.put("dxQueryToken", dxToken);
                    item.put("period", String.valueOf(r.get("period")));
                    item.put("kind", "AGGREGATE");
                    item.put("records", ((Number) r.get("records")).longValue());
                    item.put("numericSum", r.get("numeric_sum"));
                    item.put("lastUpdatedAt", r.get("last_updated_at") == null
                            ? null : r.get("last_updated_at").toString());
                    rows.add(item);
                }
            }

            if (parsedKind == null || parsedKind == FacilitySummaryRow.Kind.EVENT) {
                final String evtSql =
                        "SELECT COALESCE(edv.data_element_uid, e.program_stage_uid) AS data_element_uid, "
                      + "       COALESCE(de.display_name, ps.display_name, e.program_stage_uid) AS de_name, "
                      + "       e.program_stage_uid AS disagg_uid, "
                      + "       COALESCE(p.display_name, e.program_uid) || ' · ' "
                      + "         || COALESCE(ps.display_name, e.program_stage_uid) AS disagg_name, "
                      + "       to_char(e.occurred_at AT TIME ZONE 'UTC', 'YYYY-MM-DD') AS period, "
                      + "       COUNT(*)::bigint AS records, "
                      + "       SUM(CASE WHEN edv.value_text ~ '^-?[0-9]+(\\.[0-9]+)?$' "
                      + "                THEN edv.value_text::double precision ELSE NULL END) AS numeric_sum, "
                      + "       MAX(e.occurred_at) AS last_updated_at "
                      + "FROM der.event e "
                      + "LEFT JOIN der.event_data_value edv ON edv.event_id = e.event_id "
                      + "LEFT JOIN der.metadata_data_element de ON de.dhis2_uid = edv.data_element_uid "
                      + "LEFT JOIN der.metadata_program p ON p.dhis2_uid = e.program_uid "
                      + "LEFT JOIN der.metadata_program_stage ps ON ps.dhis2_uid = e.program_stage_uid "
                      + "GROUP BY COALESCE(edv.data_element_uid, e.program_stage_uid), "
                      + "         COALESCE(de.display_name, ps.display_name, e.program_stage_uid), "
                      + "         e.program_stage_uid, p.display_name, e.program_uid, ps.display_name, "
                      + "         to_char(e.occurred_at AT TIME ZONE 'UTC', 'YYYY-MM-DD') "
                      + "ORDER BY period DESC, de_name ASC "
                      + "LIMIT ?";
                for (final Map<String, Object> r : jdbc.queryForList(evtSql, capped)) {
                    final String deUid = String.valueOf(r.get("data_element_uid"));
                    final Map<String, Object> item = new LinkedHashMap<>();
                    item.put("dataElementUid", deUid);
                    item.put("dataElementName", String.valueOf(r.get("de_name")));
                    item.put("disaggregationUid", r.get("disagg_uid"));
                    item.put("disaggregationName", String.valueOf(r.get("disagg_name")));
                    item.put("dxQueryToken", deUid);
                    item.put("period", String.valueOf(r.get("period")));
                    item.put("kind", "EVENT");
                    item.put("records", ((Number) r.get("records")).longValue());
                    item.put("numericSum", r.get("numeric_sum"));
                    item.put("lastUpdatedAt", r.get("last_updated_at") == null
                            ? null : r.get("last_updated_at").toString());
                    rows.add(item);
                }
            }
        }

        final Instant refreshed = svc.lastRefreshedAt();
        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("orgUnitId", orgUnitId);
        body.put("orgUnitName", orgUnitName);
        body.put("rows", rows);
        body.put("lastRefreshedAt", refreshed == null ? null : refreshed.toString());
        return ResponseEntity.ok(body);
    }

    /**
     * Comprehensive local metrics &amp; indicators summary combining definitions,
     * resolved program names, and materialized cell values from
     * {@code der.analytics_definition} and {@code der.analytics_cell}.
     */
    @GetMapping("/metrics-summary")
    public ResponseEntity<Map<String, Object>> metricsSummary() {
        final List<Map<String, Object>> definitions = new ArrayList<>();
        final List<Map<String, Object>> cells = new ArrayList<>();
        long totalCells = 0;

        if (jdbc != null) {
            try {
                final String defSql =
                        "SELECT d.id::text AS id, d.code, d.display_name, d.source_uid, "
                      + "       d.analytics_type, d.aggregation_type, d.date_anchor, "
                      + "       d.support_state, d.unsupported_reason, "
                      + "       COALESCE(p.display_name, d.program_uid) AS program_name, "
                      + "       COUNT(c.period_key)::bigint AS cell_count, "
                      + "       COUNT(DISTINCT c.period_key)::bigint AS period_count, "
                      + "       MAX(c.period_key) AS latest_period, "
                      + "       MAX(c.freshness_at) AS last_computed_at, "
                      + "       (SELECT c2.value FROM der.analytics_cell c2 "
                      + "        WHERE c2.metric_id = d.id "
                      + "        ORDER BY c2.period_key DESC, c2.freshness_at DESC LIMIT 1) AS latest_value, "
                      + "       COALESCE(SUM(c.count_value), 0)::bigint AS total_count "
                      + "FROM der.analytics_definition d "
                      + "LEFT JOIN der.metadata_program p ON p.dhis2_uid = d.program_uid "
                      + "LEFT JOIN der.analytics_cell c ON c.metric_id = d.id "
                      + "GROUP BY d.id, d.code, d.display_name, d.source_uid, "
                      + "         d.analytics_type, d.aggregation_type, d.date_anchor, "
                      + "         d.support_state, d.unsupported_reason, p.display_name, d.program_uid "
                      + "ORDER BY CASE WHEN d.support_state = 'READY' THEN 0 ELSE 1 END, "
                      + "         d.display_name ASC";
                for (final Map<String, Object> r : jdbc.queryForList(defSql)) {
                    final long cc = ((Number) r.get("cell_count")).longValue();
                    totalCells += cc;
                    final Map<String, Object> item = new LinkedHashMap<>();
                    item.put("id", r.get("id"));
                    item.put("code", r.get("code"));
                    item.put("displayName", r.get("display_name"));
                    item.put("sourceUid", r.get("source_uid"));
                    item.put("analyticsType", r.get("analytics_type"));
                    item.put("aggregationType", r.get("aggregation_type"));
                    item.put("dateAnchor", r.get("date_anchor"));
                    item.put("programName", r.get("program_name"));
                    item.put("supportState", r.get("support_state"));
                    item.put("unsupportedReason", r.get("unsupported_reason"));
                    item.put("cellCount", cc);
                    item.put("periodCount", ((Number) r.get("period_count")).longValue());
                    item.put("latestPeriod", r.get("latest_period"));
                    item.put("latestValue", r.get("latest_value"));
                    item.put("totalCount", ((Number) r.get("total_count")).longValue());
                    item.put("lastComputedAt", r.get("last_computed_at") == null
                            ? null : r.get("last_computed_at").toString());
                    definitions.add(item);
                }

                final String cellSql =
                        "SELECT d.id::text AS metric_id, d.display_name AS metric_name, "
                      + "       d.analytics_type, c.period_key, c.dimension_key, "
                      + "       c.value, c.count_value, c.quality_state, c.freshness_at "
                      + "FROM der.analytics_cell c "
                      + "JOIN der.analytics_definition d ON d.id = c.metric_id "
                      + "ORDER BY c.period_key DESC, d.display_name ASC, c.dimension_key ASC "
                      + "LIMIT 200";
                for (final Map<String, Object> r : jdbc.queryForList(cellSql)) {
                    final Map<String, Object> cell = new LinkedHashMap<>();
                    cell.put("metricId", r.get("metric_id"));
                    cell.put("metricName", r.get("metric_name"));
                    cell.put("analyticsType", r.get("analytics_type"));
                    cell.put("periodKey", r.get("period_key"));
                    cell.put("dimensionKey", r.get("dimension_key") == null
                            ? "" : String.valueOf(r.get("dimension_key")));
                    cell.put("value", r.get("value"));
                    cell.put("countValue", r.get("count_value"));
                    cell.put("qualityState", r.get("quality_state"));
                    cell.put("freshnessAt", r.get("freshness_at") == null
                            ? null : r.get("freshness_at").toString());
                    cells.add(cell);
                }
            } catch (Exception ignored) {
                // Return empty lists cleanly if tables are not yet initialized.
            }
        }

        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("definitions", definitions);
        body.put("cells", cells);
        body.put("totalCells", totalCells);
        return ResponseEntity.ok(body);
    }

    @GetMapping("/rejections")
    public ResponseEntity<Map<String, Object>> rejections(
            @RequestParam(name = "limit", defaultValue = "500") final int limit) {
        return ResponseEntity.ok(Map.of("count", svc.rejections(limit)));
    }

    @PostMapping("/refresh")
    public ResponseEntity<Map<String, Object>> refresh() {
        try {
            svc.refreshNow();
            return ResponseEntity.ok(Map.of("outcome", "OK",
                    "lastRefreshedAt", String.valueOf(svc.lastRefreshedAt())));
        } catch (RuntimeException ex) {
            return ResponseEntity.status(500).body(Map.of(
                    "code", "ANALYTICS_REFRESH_FAILED",
                    "message", String.valueOf(ex.getMessage())));
        }
    }

    @GetMapping("/settings")
    public ResponseEntity<Map<String, Object>> getSettings() {
        final Map<String, Object> merged = defaultSettings();
        if (jdbc != null && mapper != null) {
            try {
                final List<String> rows = jdbc.queryForList(
                        "SELECT value::text FROM der.admin_setting WHERE key = ?",
                        String.class, SETTINGS_KEY);
                if (!rows.isEmpty() && rows.get(0) != null) {
                    final Map<String, Object> stored = mapper.readValue(
                            rows.get(0), new TypeReference<Map<String, Object>>() { });
                    merged.putAll(stored);
                }
            } catch (Exception ex) {
                // Fall back to defaults cleanly if setting is not yet stored.
            }
        }
        merged.put("standardEndpoints", STANDARD_ENDPOINTS);
        return ResponseEntity.ok(merged);
    }

    @PutMapping(path = "/settings", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> updateSettings(
            final Authentication auth,
            @RequestBody final Map<String, Object> body) {
        final Map<String, Object> next = defaultSettings();
        if (body != null) {
            if (body.get("refreshCron") instanceof String cron && !cron.isBlank()) {
                next.put("refreshCron", cron.trim());
            }
            if (body.get("columnarFlushMinutes") instanceof Number n) {
                next.put("columnarFlushMinutes", Math.max(0, Math.min(1440, n.intValue())));
            }
            if (body.get("minCellSize") instanceof Number n) {
                next.put("minCellSize", Math.max(0, Math.min(100, n.intValue())));
            }
            if (body.get("enabled") instanceof Boolean b) {
                next.put("enabled", b);
            }
        }
        // Analytics data is strictly local-only on DER Server.
        next.put("scope", "LOCAL_ONLY");
        next.put("centralReconciliationEnabled", false);
        next.put("updatedAt", Instant.now().toString());
        if (jdbc != null && mapper != null) {
            try {
                final String actor = auth != null && auth.getName() != null
                        ? auth.getName() : "system";
                final String json = mapper.writeValueAsString(next);
                jdbc.update(
                        "INSERT INTO der.admin_setting (key, value, updated_by, updated_at) "
                      + "VALUES (?, CAST(? AS jsonb), ?, now()) "
                      + "ON CONFLICT (key) DO UPDATE SET "
                      + "  value = EXCLUDED.value, "
                      + "  updated_by = EXCLUDED.updated_by, "
                      + "  updated_at = now()",
                        SETTINGS_KEY, json, actor);
            } catch (Exception ex) {
                return ResponseEntity.status(500).body(Map.of(
                        "code", "ANALYTICS_SETTINGS_SAVE_FAILED",
                        "message", String.valueOf(ex.getMessage())));
            }
        }
        next.put("standardEndpoints", STANDARD_ENDPOINTS);
        return ResponseEntity.ok(next);
    }

    private static Map<String, Object> defaultSettings() {
        final Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", true);
        m.put("scope", "LOCAL_ONLY");
        m.put("refreshCron", "0 0 * * * ?");
        m.put("columnarFlushMinutes", 15);
        m.put("minCellSize", 0);
        m.put("centralReconciliationEnabled", false);
        return m;
    }

    private static FacilitySummaryRow.Kind parseKind(final String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return FacilitySummaryRow.Kind.valueOf(raw.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static Map<String, Object> toJson(final FacilitySummaryRow r) {
        final Map<String, Object> m = new LinkedHashMap<>();
        m.put("orgUnitId", r.orgUnitId());
        m.put("period", r.period());
        m.put("kind", r.kind().name());
        m.put("n", r.n());
        m.put("refreshedAt", r.refreshedAt().toString());
        return m;
    }
}
