package ug.ac.mak.der.integration.dhis2.emulator;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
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
 * DHIS2 {@code /api/analytics/events/**} + {@code /api/analytics/enrollments/**}
 * powering Line Listing, Event Reports, Event Charts, Maps Event Layer,
 * and Dashboard event widgets.
 *
 * <p>Queries the real edge tables ({@code der.edge_tracker_event},
 * {@code der.event} + {@code der.event_data_value}, {@code der.edge_enrollment},
 * {@code der.tracked_entity}), resolves {@code USER_ORGUNIT*} and relative
 * periods, projects requested dataElement / attribute columns (including
 * {@code stageUid.deUid} dot notation used by Line Listing), and populates
 * {@code metaData.items} with real display names.</p>
 */
@RestController
@RequestMapping(path = "/api/analytics", produces = MediaType.APPLICATION_JSON_VALUE)
public class EventAnalyticsController {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Set<String> RESERVED_DIMS = Set.of("pe", "ou", "eventdate", "enrollmentdate", "incidentdate");
    private static final int MAX_CACHE_ENTRIES = 128;

    private final JdbcTemplate jdbc;
    private final ObjectProvider<OrgUnitBindingService> bindingProvider;
    private final LocalAnalyticsEvaluator localEvaluator;
    private QueryGovernor queryGovernor;
    private AnalyticsWriteEpoch writeEpoch;

    private final Map<String, Map<String, Object>> queryCache =
            Collections.synchronizedMap(new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(
                        final Map.Entry<String, Map<String, Object>> eldest) {
                    return size() > MAX_CACHE_ENTRIES;
                }
            });

    @Autowired
    public EventAnalyticsController(
            final JdbcTemplate jdbc,
            final ObjectProvider<OrgUnitBindingService> bindingProvider) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.bindingProvider = bindingProvider;
        this.localEvaluator = new LocalAnalyticsEvaluator(jdbc);
    }

    public EventAnalyticsController(final JdbcTemplate jdbc) {
        this(jdbc, null);
    }

    @Autowired(required = false)
    public void setQueryGovernor(final QueryGovernor governor) {
        this.queryGovernor = governor;
    }

    @Autowired(required = false)
    public void setWriteEpoch(final AnalyticsWriteEpoch epoch) {
        this.writeEpoch = epoch;
    }

    // ---- events aggregate ----

    /** Backward-compatible 7-arg helper for direct unit tests. */
    public ResponseEntity<Map<String, Object>> eventsAggregate(
            final Authentication auth,
            final String program,
            final List<String> dimensions,
            final List<String> filters,
            final String stage,
            final String startDate,
            final String endDate) {
        return eventsAggregate(auth, program, dimensions, filters, stage,
                startDate, endDate, null, null);
    }

    @GetMapping("/events/aggregate/{program}")
    public ResponseEntity<Map<String, Object>> eventsAggregate(
            final Authentication auth,
            @PathVariable("program") final String program,
            @RequestParam(name = "dimension", required = false) final List<String> dimensions,
            @RequestParam(name = "filter", required = false) final List<String> filters,
            @RequestParam(name = "stage", required = false) final String stage,
            @RequestParam(name = "startDate", required = false) final String startDate,
            @RequestParam(name = "endDate", required = false) final String endDate,
            @RequestParam(name = "value", required = false) final String valueDimension,
            @RequestParam(name = "aggregationType", required = false) final String aggregationType) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final String cacheKey = writeEpoch == null ? null
                : "evAgg|" + writeEpoch.current() + "|" + principal.getName() + "|" + program
                + "|" + dimensions + "|" + filters + "|" + stage + "|" + startDate + "|" + endDate
                + "|" + valueDimension + "|" + aggregationType;
        if (cacheKey != null) {
            final Map<String, Object> cached = queryCache.get(cacheKey);
            if (cached != null) {
                return ResponseEntity.ok(cached);
            }
        }
        return runGoverned(principal, cacheKey, () -> {
            final Map<String, List<String>> dims = parseDimensions(dimensions);
            final Map<String, List<String>> flt = parseDimensions(filters);
            resolveRelativePeriods(dims);
            resolveRelativePeriods(flt);
            resolveUserOrgUnits(dims);
            resolveUserOrgUnits(flt);

            final List<String> dxItems = mergeLists(dims.get("dx"), flt.get("dx"));
            if (!dxItems.isEmpty()) {
                final List<String> axes = new ArrayList<>(dims.keySet());
                final List<List<Object>> piRows = new ArrayList<>();
                localEvaluator.appendProgramIndicatorRows(piRows, axes, dxItems, Set.of(),
                        mergeLists(dims.get("pe"), flt.get("pe")),
                        mergeLists(dims.get("ou"), flt.get("ou")),
                        Map.of(), false);
                return ResponseEntity.ok(buildAggregateBody(axes, piRows, dims, flt));
            }

            final List<String> axes = dims.keySet().stream()
                    .filter(k -> !"eventdate".equalsIgnoreCase(k))
                    .toList();
            final List<String> periods = mergeLists(dims.get("pe"), flt.get("pe"));
            final List<UnifiedEvent> events = loadUnifiedEvents(program, stage,
                    mergeLists(dims.get("ou"), flt.get("ou")),
                    periods, startDate, endDate);

            final String agg = normalizeEventAgg(aggregationType, valueDimension);
            final String bareVal = valueDimension == null || valueDimension.isBlank()
                    ? null
                    : (valueDimension.contains(".")
                            ? valueDimension.substring(valueDimension.lastIndexOf('.') + 1)
                            : valueDimension);

            final Map<List<String>, EventAggBucket> buckets = new LinkedHashMap<>();
            for (final UnifiedEvent ev : events) {
                final Double num = extractValueForAgg(ev.dataValues(), bareVal, agg);
                if (num == null) {
                    continue;
                }
                final List<String> key = new ArrayList<>(axes.size());
                for (final String ax : axes) {
                    if ("pe".equals(ax)) {
                        key.add(ev.periodYm());
                    } else if ("ou".equals(ax)) {
                        key.add(ev.orgUnitUid());
                    } else {
                        final String bare = ax.contains(".") ? ax.substring(ax.lastIndexOf('.') + 1) : ax;
                        key.add(ev.dataValues().getOrDefault(bare, ev.dataValues().getOrDefault(ax, "")));
                    }
                }
                buckets.computeIfAbsent(key, k -> new EventAggBucket()).add(num);
            }
            final List<List<Object>> rows = new ArrayList<>(buckets.size());
            for (final Map.Entry<List<String>, EventAggBucket> e : buckets.entrySet()) {
                final List<Object> row = new ArrayList<>(axes.size() + 1);
                row.addAll(e.getKey());
                row.add(LocalAnalyticsEvaluator.formatDouble(e.getValue().result(agg)));
                rows.add(row);
            }
            return ResponseEntity.ok(buildAggregateBody(axes, rows, dims, flt));
        });
    }

    // ---- events query (Line Listing App + Maps Event Layer) ----

    @GetMapping("/events/query/{program}")
    public ResponseEntity<Map<String, Object>> eventsQuery(
            final Authentication auth,
            @PathVariable("program") final String program,
            @RequestParam(name = "dimension", required = false) final List<String> dimensions,
            @RequestParam(name = "filter", required = false) final List<String> filters,
            @RequestParam(name = "stage", required = false) final String stage,
            @RequestParam(name = "startDate", required = false) final String startDate,
            @RequestParam(name = "endDate", required = false) final String endDate,
            @RequestParam(name = "pageSize", defaultValue = "100") final int pageSize,
            @RequestParam(name = "page", defaultValue = "1") final int page) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, List<String>> dims = parseDimensions(dimensions);
        final Map<String, List<String>> flt = parseDimensions(filters);
        resolveRelativePeriods(dims);
        resolveRelativePeriods(flt);
        resolveUserOrgUnits(dims);
        resolveUserOrgUnits(flt);

        // Extract dynamic dataElement / TEA dimension columns requested by Line Listing
        final List<String> extraCols = new ArrayList<>();
        for (final String dimKey : dims.keySet()) {
            if (!RESERVED_DIMS.contains(dimKey.toLowerCase(Locale.ROOT))) {
                extraCols.add(dimKey);
            }
        }

        final List<UnifiedEvent> allEvents = loadUnifiedEvents(program, stage,
                mergeLists(dims.get("ou"), flt.get("ou")),
                mergeLists(dims.get("pe"), flt.get("pe")),
                startDate, endDate);

        final int safeSize = Math.max(1, Math.min(pageSize, 500));
        final int safePage = Math.max(1, page);
        final int total = allEvents.size();
        final int from = Math.min((safePage - 1) * safeSize, total);
        final int to = Math.min(from + safeSize, total);
        final List<UnifiedEvent> slice = allEvents.subList(from, to);

        final Map<String, String> ouNames = lookupNames("der.metadata_organisation_unit",
                slice.stream().map(UnifiedEvent::orgUnitUid).toList());
        final Map<String, OuGeoInfo> ouGeo = lookupOrgUnitGeo(
                slice.stream().map(UnifiedEvent::orgUnitUid).toList());
        final Map<String, String> deNames = lookupExtraColumnNames(extraCols);

        final List<Map<String, Object>> headers = new ArrayList<>();
        headers.add(queryHeader("psi", "Event", "TEXT"));
        headers.add(queryHeader("ps", "Program stage", "TEXT"));
        headers.add(queryHeader("eventdate", "Event date", "DATETIME"));
        headers.add(queryHeader("longitude", "Longitude", "NUMBER"));
        headers.add(queryHeader("latitude", "Latitude", "NUMBER"));
        headers.add(queryHeader("ouname", "Organisation unit name", "TEXT"));
        headers.add(queryHeader("oucode", "Organisation unit code", "TEXT"));
        headers.add(queryHeader("ou", "Organisation unit", "TEXT"));
        headers.add(queryHeader("eventstatus", "Event status", "TEXT"));
        headers.add(queryHeader("geometry", "Geometry", "TEXT"));
        for (final String col : extraCols) {
            headers.add(queryHeader(col, deNames.getOrDefault(col, col), "TEXT"));
        }

        final List<List<Object>> rows = new ArrayList<>(slice.size());
        for (final UnifiedEvent ev : slice) {
            final OuGeoInfo geo = ouGeo.get(ev.orgUnitUid());
            final List<Object> row = new ArrayList<>(headers.size());
            row.add(ev.eventUid());
            row.add(ev.programStageUid());
            row.add(ev.occurredAt());
            row.add(geo != null ? geo.lon : "");
            row.add(geo != null ? geo.lat : "");
            row.add(ouNames.getOrDefault(ev.orgUnitUid(), ev.orgUnitUid()));
            row.add(geo != null ? geo.code : "");
            row.add(ev.orgUnitUid());
            row.add(ev.status());
            row.add(geo != null ? geo.geometryJson : "");
            for (final String col : extraCols) {
                final String bareUid = col.contains(".") ? col.substring(col.lastIndexOf('.') + 1) : col;
                row.add(ev.dataValues().getOrDefault(bareUid, ev.dataValues().getOrDefault(col, "")));
            }
            rows.add(row);
        }

        final Map<String, List<String>> metaDims = mergeDimensionMaps(dims, flt);
        final List<String> allOuIds = new ArrayList<>(slice.stream().map(UnifiedEvent::orgUnitUid).toList());
        if (metaDims.get("ou") != null) {
            allOuIds.addAll(metaDims.get("ou"));
        }
        final Map<String, String> allOuNames = lookupNames("der.metadata_organisation_unit", allOuIds);
        final Map<String, Object> items = buildMetaItems(allOuNames, deNames, metaDims);
        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("headers", headers);
        body.put("metaData", Map.of(
                "items", items,
                "dimensions", metaDims,
                "pager", Map.of("page", safePage, "pageSize", safeSize,
                        "total", total,
                        "pageCount", (int) Math.ceil(total / (double) safeSize))));
        body.put("rows", rows);
        body.put("width", headers.size());
        body.put("height", rows.size());
        return ResponseEntity.ok(body);
    }

    // ---- enrollments aggregate & query (backed by REAL der.edge_enrollment) ----

    /** Backward-compatible 6-arg helper for direct unit tests. */
    public ResponseEntity<Map<String, Object>> enrollmentsAggregate(
            final Authentication auth,
            final String program,
            final List<String> dimensions,
            final List<String> filters,
            final String startDate,
            final String endDate) {
        return enrollmentsAggregate(auth, program, dimensions, filters,
                startDate, endDate, null, null);
    }

    @GetMapping("/enrollments/aggregate/{program}")
    public ResponseEntity<Map<String, Object>> enrollmentsAggregate(
            final Authentication auth,
            @PathVariable("program") final String program,
            @RequestParam(name = "dimension", required = false) final List<String> dimensions,
            @RequestParam(name = "filter", required = false) final List<String> filters,
            @RequestParam(name = "startDate", required = false) final String startDate,
            @RequestParam(name = "endDate", required = false) final String endDate,
            @RequestParam(name = "value", required = false) final String valueDimension,
            @RequestParam(name = "aggregationType", required = false) final String aggregationType) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final String cacheKey = writeEpoch == null ? null
                : "enAgg|" + writeEpoch.current() + "|" + principal.getName() + "|" + program
                + "|" + dimensions + "|" + filters + "|" + startDate + "|" + endDate
                + "|" + valueDimension + "|" + aggregationType;
        if (cacheKey != null) {
            final Map<String, Object> cached = queryCache.get(cacheKey);
            if (cached != null) {
                return ResponseEntity.ok(cached);
            }
        }
        return runGoverned(principal, cacheKey, () -> {
            final Map<String, List<String>> dims = parseDimensions(dimensions);
            final Map<String, List<String>> flt = parseDimensions(filters);
            resolveRelativePeriods(dims);
            resolveRelativePeriods(flt);
            resolveUserOrgUnits(dims);
            resolveUserOrgUnits(flt);

            final List<String> dxItems = mergeLists(dims.get("dx"), flt.get("dx"));
            if (!dxItems.isEmpty()) {
                final List<String> axes = new ArrayList<>(dims.keySet());
                final List<List<Object>> piRows = new ArrayList<>();
                localEvaluator.appendProgramIndicatorRows(piRows, axes, dxItems, Set.of(),
                        mergeLists(dims.get("pe"), flt.get("pe")),
                        mergeLists(dims.get("ou"), flt.get("ou")),
                        Map.of(), false);
                return ResponseEntity.ok(buildAggregateBody(axes, piRows, dims, flt));
            }

            final List<String> axes = dims.keySet().stream()
                    .filter(k -> !"enrollmentdate".equalsIgnoreCase(k)
                            && !"incidentdate".equalsIgnoreCase(k))
                    .toList();
            final List<UnifiedEnrollment> enrols = loadUnifiedEnrollments(program,
                    mergeLists(dims.get("ou"), flt.get("ou")),
                    mergeLists(dims.get("pe"), flt.get("pe")),
                    startDate, endDate);

            final String agg = normalizeEventAgg(aggregationType, valueDimension);
            final String bareVal = valueDimension == null || valueDimension.isBlank()
                    ? null
                    : (valueDimension.contains(".")
                            ? valueDimension.substring(valueDimension.lastIndexOf('.') + 1)
                            : valueDimension);

            final Map<List<String>, EventAggBucket> buckets = new LinkedHashMap<>();
            for (final UnifiedEnrollment en : enrols) {
                final Double num = extractValueForAgg(en.attributes(), bareVal, agg);
                if (num == null) {
                    continue;
                }
                final List<String> key = new ArrayList<>(axes.size());
                for (final String ax : axes) {
                    if ("pe".equals(ax)) {
                        key.add(en.periodYm());
                    } else if ("ou".equals(ax)) {
                        key.add(en.orgUnitUid());
                    } else {
                        final String bare = ax.contains(".") ? ax.substring(ax.lastIndexOf('.') + 1) : ax;
                        key.add(en.attributes().getOrDefault(bare, ""));
                    }
                }
                buckets.computeIfAbsent(key, k -> new EventAggBucket()).add(num);
            }
            final List<List<Object>> rows = new ArrayList<>(buckets.size());
            for (final Map.Entry<List<String>, EventAggBucket> e : buckets.entrySet()) {
                final List<Object> row = new ArrayList<>(axes.size() + 1);
                row.addAll(e.getKey());
                row.add(LocalAnalyticsEvaluator.formatDouble(e.getValue().result(agg)));
                rows.add(row);
            }
            return ResponseEntity.ok(buildAggregateBody(axes, rows, dims, flt));
        });
    }

    @GetMapping("/enrollments/query/{program}")
    public ResponseEntity<Map<String, Object>> enrollmentsQuery(
            final Authentication auth,
            @PathVariable("program") final String program,
            @RequestParam(name = "dimension", required = false) final List<String> dimensions,
            @RequestParam(name = "filter", required = false) final List<String> filters,
            @RequestParam(name = "startDate", required = false) final String startDate,
            @RequestParam(name = "endDate", required = false) final String endDate,
            @RequestParam(name = "pageSize", defaultValue = "100") final int pageSize,
            @RequestParam(name = "page", defaultValue = "1") final int page) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, List<String>> dims = parseDimensions(dimensions);
        final Map<String, List<String>> flt = parseDimensions(filters);
        resolveRelativePeriods(dims);
        resolveRelativePeriods(flt);
        resolveUserOrgUnits(dims);
        resolveUserOrgUnits(flt);

        final List<String> extraCols = new ArrayList<>();
        for (final String dimKey : dims.keySet()) {
            if (!RESERVED_DIMS.contains(dimKey.toLowerCase(Locale.ROOT))) {
                extraCols.add(dimKey);
            }
        }

        final List<UnifiedEnrollment> all = loadUnifiedEnrollments(program,
                mergeLists(dims.get("ou"), flt.get("ou")),
                mergeLists(dims.get("pe"), flt.get("pe")),
                startDate, endDate);

        final int safeSize = Math.max(1, Math.min(pageSize, 500));
        final int safePage = Math.max(1, page);
        final int total = all.size();
        final int from = Math.min((safePage - 1) * safeSize, total);
        final int to = Math.min(from + safeSize, total);
        final List<UnifiedEnrollment> slice = all.subList(from, to);

        final Map<String, String> ouNames = lookupNames("der.metadata_organisation_unit",
                slice.stream().map(UnifiedEnrollment::orgUnitUid).toList());
        final Map<String, String> colNames = lookupExtraColumnNames(extraCols);

        final List<Map<String, Object>> headers = new ArrayList<>();
        headers.add(header("pi", "Enrollment", "TEXT"));
        headers.add(header("tei", "Tracked entity instance", "TEXT"));
        headers.add(header("enrollmentdate", "Enrollment date", "DATETIME"));
        headers.add(header("incidentdate", "Incident date", "DATETIME"));
        headers.add(header("ouname", "Organisation unit name", "TEXT"));
        headers.add(header("ou", "Organisation unit", "TEXT"));
        headers.add(header("enrollmentstatus", "Enrollment status", "TEXT"));
        for (final String col : extraCols) {
            headers.add(header(col, colNames.getOrDefault(col, col), "TEXT"));
        }

        final List<List<Object>> rows = new ArrayList<>(slice.size());
        for (final UnifiedEnrollment en : slice) {
            final List<Object> row = new ArrayList<>(headers.size());
            row.add(en.enrollmentUid());
            row.add(en.teiUid());
            row.add(en.enrollmentDate());
            row.add(en.incidentDate());
            row.add(ouNames.getOrDefault(en.orgUnitUid(), en.orgUnitUid()));
            row.add(en.orgUnitUid());
            row.add(en.status());
            for (final String col : extraCols) {
                final String bare = col.contains(".") ? col.substring(col.lastIndexOf('.') + 1) : col;
                row.add(en.attributes().getOrDefault(bare, ""));
            }
            rows.add(row);
        }

        final Map<String, List<String>> metaDims = mergeDimensionMaps(dims, flt);
        final List<String> allOuIds = new ArrayList<>(slice.stream().map(UnifiedEnrollment::orgUnitUid).toList());
        if (metaDims.get("ou") != null) {
            allOuIds.addAll(metaDims.get("ou"));
        }
        final Map<String, String> allOuNames = lookupNames("der.metadata_organisation_unit", allOuIds);
        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("headers", headers);
        body.put("metaData", Map.of(
                "items", buildMetaItems(allOuNames, colNames, metaDims),
                "dimensions", metaDims,
                "pager", Map.of("page", safePage, "pageSize", safeSize,
                        "total", total,
                        "pageCount", (int) Math.ceil(total / (double) safeSize))));
        body.put("rows", rows);
        body.put("width", headers.size());
        body.put("height", rows.size());
        return ResponseEntity.ok(body);
    }

    // ---- unified data loaders (SQL date-pushed, batch-hydrated, no N+1) ----

    private List<UnifiedEvent> loadUnifiedEvents(final String program,
                                                 final String stage,
                                                 final List<String> ous,
                                                 final List<String> periods,
                                                 final String startDate,
                                                 final String endDate) {
        final Map<String, UnifiedEvent> byId = new LinkedHashMap<>();
        final LocalDate[] dateBounds = computeEffectiveDateBounds(periods, startDate, endDate);
        // 1. Canonical tracker events (der.edge_tracker_event)
        try {
            final StringBuilder sql = new StringBuilder(
                    "SELECT event_uid, program_stage_uid, org_unit_uid, occurred_date, status, "
                            + "data_values::text AS dv FROM der.edge_tracker_event WHERE program_uid = ?");
            final List<Object> params = new ArrayList<>();
            params.add(program);
            if (stage != null && !stage.isBlank()) {
                sql.append(" AND program_stage_uid = ?");
                params.add(stage);
            }
            appendIn(sql, params, "org_unit_uid", ous);
            LocalAnalyticsEvaluator.appendDateRangeClause(sql, params, "occurred_date", dateBounds, false);
            sql.append(" ORDER BY occurred_date DESC LIMIT 50000");
            jdbc.query(sql.toString(), rs -> {
                final String uid = rs.getString("event_uid");
                final String date = rs.getDate("occurred_date").toLocalDate().toString();
                if (!matchesPeriodOrDate(date, periods, startDate, endDate)) {
                    return;
                }
                byId.put(uid, new UnifiedEvent(
                        uid, rs.getString("program_stage_uid"), rs.getString("org_unit_uid"),
                        date + "T00:00:00Z", date.replace("-", "").substring(0, 6),
                        rs.getString("status"), parseFlatMap(rs.getString("dv"))));
            }, params.toArray());
        } catch (final RuntimeException ignored) {
            // table absent in unit test mocks
        }

        // 2. Event-program / legacy events (der.event + batch-loaded der.event_data_value)
        try {
            final StringBuilder sql = new StringBuilder(
                    "SELECT event_id, program_stage_uid, org_unit_uid, occurred_at, status "
                            + "FROM der.event WHERE program_uid = ?");
            final List<Object> params = new ArrayList<>();
            params.add(program);
            if (stage != null && !stage.isBlank()) {
                sql.append(" AND program_stage_uid = ?");
                params.add(stage);
            }
            appendIn(sql, params, "org_unit_uid", ous);
            LocalAnalyticsEvaluator.appendDateRangeClause(sql, params, "occurred_at", dateBounds, true);
            sql.append(" ORDER BY occurred_at DESC LIMIT 50000");
            final List<Map<String, Object>> evRows = jdbc.queryForList(sql.toString(), params.toArray());
            final List<Object> idsToHydrate = new ArrayList<>();
            for (final Map<String, Object> r : evRows) {
                final String uid = String.valueOf(r.get("event_id"));
                if (!byId.containsKey(uid)) {
                    idsToHydrate.add(r.get("event_id"));
                }
            }
            final Map<String, Map<String, String>> batchDvs = loadBatchEventDataValues(idsToHydrate);
            for (final Map<String, Object> r : evRows) {
                final String uid = String.valueOf(r.get("event_id"));
                if (byId.containsKey(uid)) {
                    continue;
                }
                final String ts = r.get("occurred_at") == null ? "" : r.get("occurred_at").toString();
                final String day = ts.length() >= 10 ? ts.substring(0, 10) : "";
                if (!matchesPeriodOrDate(day, periods, startDate, endDate)) {
                    continue;
                }
                final Map<String, String> dvs = batchDvs.getOrDefault(uid, Map.of());
                final String ym = day.length() >= 7 ? day.substring(0, 4) + day.substring(5, 7) : "";
                byId.put(uid, new UnifiedEvent(
                        uid, String.valueOf(r.get("program_stage_uid")),
                        String.valueOf(r.get("org_unit_uid")), ts, ym,
                        String.valueOf(r.get("status")), dvs));
            }
        } catch (final RuntimeException ignored) {
            // mock-safe
        }
        return new ArrayList<>(byId.values());
    }

    private Map<String, Map<String, String>> loadBatchEventDataValues(final List<Object> eventIds) {
        final Map<String, Map<String, String>> out = new HashMap<>();
        if (eventIds.isEmpty()) {
            return out;
        }
        final int chunkSize = 500;
        for (int i = 0; i < eventIds.size(); i += chunkSize) {
            final List<Object> chunk = eventIds.subList(i, Math.min(i + chunkSize, eventIds.size()));
            final String placeholders = String.join(",", Collections.nCopies(chunk.size(), "?"));
            try {
                jdbc.query(
                        "SELECT event_id::text AS eid, data_element_uid, value_text "
                                + "FROM der.event_data_value WHERE event_id IN (" + placeholders + ")",
                        rs -> {
                            out.computeIfAbsent(rs.getString("eid"), k -> new LinkedHashMap<>())
                                    .put(rs.getString("data_element_uid"), rs.getString("value_text"));
                        },
                        chunk.toArray());
            } catch (final RuntimeException ignored) {
                // mock-safe
            }
        }
        return out;
    }

    private List<UnifiedEnrollment> loadUnifiedEnrollments(final String program,
                                                           final List<String> ous,
                                                           final List<String> periods,
                                                           final String startDate,
                                                           final String endDate) {
        final List<UnifiedEnrollment> out = new ArrayList<>();
        final LocalDate[] dateBounds = computeEffectiveDateBounds(periods, startDate, endDate);
        try {
            final StringBuilder sql = new StringBuilder(
                    "SELECT e.enrollment_uid, e.tei_uid, e.org_unit_uid, e.enrollment_date, "
                            + "e.incident_date, e.status, t.attributes::text AS attrs "
                            + "FROM der.edge_enrollment e "
                            + "LEFT JOIN der.tracked_entity t ON t.tei_uid = e.tei_uid "
                            + "WHERE e.program_uid = ?");
            final List<Object> params = new ArrayList<>();
            params.add(program);
            appendIn(sql, params, "e.org_unit_uid", ous);
            LocalAnalyticsEvaluator.appendDateRangeClause(sql, params, "e.enrollment_date", dateBounds, false);
            sql.append(" ORDER BY e.enrollment_date DESC LIMIT 50000");
            jdbc.query(sql.toString(), rs -> {
                final String enDate = rs.getDate("enrollment_date").toLocalDate().toString();
                if (!matchesPeriodOrDate(enDate, periods, startDate, endDate)) {
                    return;
                }
                final var inc = rs.getDate("incident_date");
                final String incDate = inc == null ? "" : inc.toLocalDate().toString();
                out.add(new UnifiedEnrollment(
                        rs.getString("enrollment_uid"),
                        rs.getString("tei_uid"),
                        rs.getString("org_unit_uid"),
                        enDate, incDate,
                        enDate.replace("-", "").substring(0, 6),
                        rs.getString("status"),
                        parseFlatMap(rs.getString("attrs"))));
            }, params.toArray());
        } catch (final RuntimeException ignored) {
            // mock-safe
        }
        return out;
    }

    private static LocalDate[] computeEffectiveDateBounds(final List<String> periods,
                                                          final String startDate,
                                                          final String endDate) {
        final LocalDate[] fromPeriods = LocalAnalyticsEvaluator.computeDateBounds(periods);
        LocalDate min = fromPeriods != null ? fromPeriods[0] : null;
        LocalDate max = fromPeriods != null ? fromPeriods[1] : null;
        if (startDate != null && startDate.length() >= 10) {
            try {
                final LocalDate sd = LocalDate.parse(startDate.substring(0, 10));
                if (min == null || sd.isAfter(min)) {
                    min = sd;
                }
            } catch (final RuntimeException ignored) { }
        }
        if (endDate != null && endDate.length() >= 10) {
            try {
                final LocalDate ed = LocalDate.parse(endDate.substring(0, 10));
                if (max == null || ed.isBefore(max)) {
                    max = ed;
                }
            } catch (final RuntimeException ignored) { }
        }
        return (min != null && max != null) ? new LocalDate[] {min, max} : null;
    }

    private ResponseEntity<Map<String, Object>> runGoverned(
            final EdgeUserPrincipal principal,
            final String cacheKey,
            final java.util.function.Supplier<ResponseEntity<Map<String, Object>>> work) {
        QueryToken token = null;
        if (queryGovernor != null) {
            try {
                token = queryGovernor.begin(principal.getName());
            } catch (final IllegalStateException saturated) {
                return ResponseEntity.status(503).body(Map.of(
                        "httpStatus", "Service Unavailable",
                        "httpStatusCode", 503,
                        "status", "ERROR",
                        "message", "Edge analytics query capacity busy; retry shortly"));
            }
        }
        try {
            final ResponseEntity<Map<String, Object>> res = work.get();
            if (token != null) {
                queryGovernor.complete(token);
            }
            if (cacheKey != null && res.getStatusCode().is2xxSuccessful() && res.getBody() != null) {
                queryCache.put(cacheKey, res.getBody());
            }
            return res;
        } catch (final RuntimeException ex) {
            if (token != null) {
                queryGovernor.fail(token);
            }
            throw ex;
        }
    }

    private static String normalizeEventAgg(final String rawAgg, final String valueDim) {
        if (rawAgg != null && !rawAgg.isBlank()) {
            final String u = rawAgg.trim().toUpperCase(Locale.ROOT);
            return "AVERAGE".equals(u) ? "AVG" : u;
        }
        return (valueDim != null && !valueDim.isBlank()) ? "SUM" : "COUNT";
    }

    private static Double extractValueForAgg(final Map<String, String> values,
                                             final String bareValUid,
                                             final String agg) {
        if (bareValUid == null) {
            return 1.0;
        }
        final String raw = values.get(bareValUid);
        if (raw == null || raw.isBlank()) {
            return null;
        }
        if ("COUNT".equals(agg)) {
            return 1.0;
        }
        if ("true".equalsIgnoreCase(raw.trim())) {
            return 1.0;
        }
        if ("false".equalsIgnoreCase(raw.trim())) {
            return 0.0;
        }
        try {
            return Double.parseDouble(raw.trim());
        } catch (final NumberFormatException ex) {
            return null;
        }
    }

    private static final class EventAggBucket {
        private double sum = 0.0;
        private long count = 0L;
        private double min = Double.POSITIVE_INFINITY;
        private double max = Double.NEGATIVE_INFINITY;

        void add(final double v) {
            sum += v;
            count++;
            if (v < min) {
                min = v;
            }
            if (v > max) {
                max = v;
            }
        }

        double result(final String agg) {
            return switch (agg) {
                case "SUM" -> sum;
                case "AVG" -> count == 0L ? 0.0 : sum / count;
                case "MIN" -> count == 0L ? 0.0 : min;
                case "MAX" -> count == 0L ? 0.0 : max;
                default -> (double) count;
            };
        }
    }

    // ---- helpers ----

    private static boolean matchesPeriodOrDate(final String isoDay,
                                               final List<String> periods,
                                               final String startDate,
                                               final String endDate) {
        if (isoDay == null || isoDay.length() < 10) {
            return true;
        }
        if (startDate != null && startDate.length() >= 10
                && isoDay.compareTo(startDate.substring(0, 10)) < 0) {
            return false;
        }
        if (endDate != null && endDate.length() >= 10
                && isoDay.compareTo(endDate.substring(0, 10)) > 0) {
            return false;
        }
        if (periods != null && !periods.isEmpty()) {
            final String y = isoDay.substring(0, 4);
            final String ym = y + isoDay.substring(5, 7);
            final String ymd = ym + isoDay.substring(8, 10);
            final int month = Integer.parseInt(isoDay.substring(5, 7));
            final String yq = y + "Q" + (((month - 1) / 3) + 1);
            final String ys = y + "S" + (month <= 6 ? 1 : 2);
            final String yb = y + "0" + (((month - 1) / 2) + 1) + "B";
            final java.time.LocalDate ld = java.time.LocalDate.parse(isoDay.substring(0, 10));
            final java.time.temporal.WeekFields wf = java.time.temporal.WeekFields.ISO;
            final String yw = ld.get(wf.weekBasedYear()) + "W" + ld.get(wf.weekOfWeekBasedYear());
            final String ybw = y + "BiW" + Math.min(26, ((ld.getDayOfYear() - 1) / 14) + 1);
            final int fyJuly = month >= 7 ? Integer.parseInt(y) : Integer.parseInt(y) - 1;
            final String yFyJuly = fyJuly + "July";
            for (final String p : periods) {
                if (p.equals(y) || p.equals(ym) || p.equals(ymd) || p.equals(yq)
                        || p.equals(ys) || p.equals(yb) || p.equals(yw)
                        || p.equals(ybw) || p.equals(yFyJuly)) {
                    return true;
                }
            }
            return false;
        }
        return true;
    }

    private void resolveUserOrgUnits(final Map<String, List<String>> dims) {
        final List<String> ou = dims.get("ou");
        if (ou == null || ou.isEmpty()) {
            return;
        }
        final OrgUnitBindingService svc = bindingProvider == null ? null : bindingProvider.getIfAvailable();
        final EdgeOrgUnitBinding binding = svc == null ? null : svc.current();
        final String bound = binding != null && binding.isBound() ? binding.orgUnitId() : null;
        final Set<String> seed = new LinkedHashSet<>();
        for (final String tok : ou) {
            if ("USER_ORGUNIT".equals(tok)) {
                if (bound != null) {
                    seed.add(bound);
                }
            } else if ("USER_ORGUNIT_CHILDREN".equals(tok)) {
                if (bound != null) {
                    try {
                        seed.addAll(jdbc.queryForList(
                                "SELECT dhis2_uid FROM der.metadata_organisation_unit WHERE parent_uid = ?",
                                String.class, bound));
                    } catch (final RuntimeException ignored) { }
                }
            } else if ("USER_ORGUNIT_GRANDCHILDREN".equals(tok)) {
                if (bound != null) {
                    try {
                        seed.addAll(jdbc.queryForList(
                                "SELECT c.dhis2_uid FROM der.metadata_organisation_unit c "
                                        + "JOIN der.metadata_organisation_unit p ON c.parent_uid = p.dhis2_uid "
                                        + "WHERE p.parent_uid = ?",
                                String.class, bound));
                    } catch (final RuntimeException ignored) { }
                }
            } else if (tok.startsWith("LEVEL-")) {
                try {
                    final int lvl = Integer.parseInt(tok.substring("LEVEL-".length()));
                    seed.addAll(jdbc.queryForList(
                            "SELECT dhis2_uid FROM der.metadata_organisation_unit WHERE level = ?",
                            String.class, lvl));
                } catch (final RuntimeException ignored) { }
            } else if (tok.startsWith("OU_GROUP-")) {
                final String gid = tok.substring("OU_GROUP-".length()).replace("\"", "");
                try {
                    seed.addAll(jdbc.queryForList(
                            "SELECT dhis2_uid FROM der.metadata_organisation_unit "
                                    + "WHERE payload->'organisationUnitGroups' @> ?::jsonb",
                            String.class, "[{\"id\":\"" + gid + "\"}]"));
                } catch (final RuntimeException ignored) { }
            } else if (!tok.startsWith("USER_ORGUNIT")) {
                seed.add(tok);
            }
        }
        // Expand descendants so querying a district/region finds facility events & enrollments.
        final Set<String> expanded = new LinkedHashSet<>(seed);
        for (final String uid : seed) {
            try {
                expanded.addAll(jdbc.queryForList(
                        "SELECT dhis2_uid FROM der.metadata_organisation_unit WHERE path LIKE ?",
                        String.class, "%/" + uid + "/%"));
            } catch (final RuntimeException ignored) { }
        }
        dims.put("ou", new ArrayList<>(expanded));
    }

    private Map<String, String> lookupNames(final String table, final List<String> uids) {
        final Set<String> distinct = new LinkedHashSet<>(uids);
        if (distinct.isEmpty()) {
            return Map.of();
        }
        final Map<String, String> out = new LinkedHashMap<>();
        try {
            final List<String> list = new ArrayList<>(distinct);
            final StringBuilder ph = new StringBuilder();
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) {
                    ph.append(',');
                }
                ph.append('?');
            }
            jdbc.query("SELECT dhis2_uid, display_name FROM " + table
                            + " WHERE dhis2_uid IN (" + ph + ")",
                    rs -> {
                        out.put(rs.getString("dhis2_uid"), rs.getString("display_name"));
                    },
                    (Object[]) list.toArray(new String[0]));
        } catch (final RuntimeException ignored) { }
        return out;
    }

    private Map<String, String> lookupExtraColumnNames(final List<String> cols) {
        if (cols.isEmpty()) {
            return Map.of();
        }
        final List<String> bare = cols.stream()
                .map(c -> c.contains(".") ? c.substring(c.lastIndexOf('.') + 1) : c)
                .toList();
        final Map<String, String> found = new LinkedHashMap<>();
        found.putAll(lookupNames("der.metadata_data_element", bare));
        found.putAll(lookupNames("der.metadata_tracked_entity_attribute", bare));
        final Map<String, String> out = new LinkedHashMap<>();
        for (final String col : cols) {
            final String b = col.contains(".") ? col.substring(col.lastIndexOf('.') + 1) : col;
            out.put(col, found.getOrDefault(b, col));
        }
        return out;
    }

    private static Map<String, List<String>> mergeDimensionMaps(
            final Map<String, List<String>> dims,
            final Map<String, List<String>> flt) {
        final Map<String, List<String>> merged = new LinkedHashMap<>();
        dims.forEach((k, v) -> merged.put(k, new ArrayList<>(new LinkedHashSet<>(v))));
        flt.forEach((k, v) -> {
            if (!merged.containsKey(k)) {
                merged.put(k, new ArrayList<>(new LinkedHashSet<>(v)));
            }
        });
        return merged;
    }

    private static Map<String, Object> buildMetaItems(final Map<String, String> ouNames,
                                                      final Map<String, String> colNames,
                                                      final Map<String, List<String>> dims) {
        final Map<String, Object> items = new LinkedHashMap<>();
        // Dimension-level metadata entries required by @dhis2/analytics PivotTableEngine & Line Listing
        for (final String dimKey : dims.keySet()) {
            items.put(dimKey, eventDimensionMetaItem(dimKey, colNames));
        }
        items.putIfAbsent("pe", eventDimensionMetaItem("pe", colNames));
        items.putIfAbsent("ou", eventDimensionMetaItem("ou", colNames));

        ouNames.forEach((uid, name) -> {
            final Map<String, Object> m = new LinkedHashMap<>();
            m.put("uid", uid);
            m.put("name", name);
            m.put("dimensionItemType", "ORGANISATION_UNIT");
            items.put(uid, m);
        });
        final List<String> ous = dims.get("ou");
        if (ous != null) {
            for (final String ou : ous) {
                items.computeIfAbsent(ou, k -> {
                    final Map<String, Object> m = new LinkedHashMap<>();
                    m.put("uid", k);
                    m.put("name", ouNames.getOrDefault(k, k));
                    m.put("dimensionItemType", "ORGANISATION_UNIT");
                    return m;
                });
            }
        }
        colNames.forEach((uid, name) -> {
            final Map<String, Object> m = new LinkedHashMap<>();
            m.put("uid", uid);
            m.put("name", name);
            m.put("dimensionType", "PROGRAM_DATA_ELEMENT");
            m.put("dimensionItemType", "PROGRAM_DATA_ELEMENT");
            m.put("valueType", "TEXT");
            items.put(uid, m);
        });
        final List<String> pes = dims.get("pe");
        if (pes != null) {
            for (final String pe : pes) {
                items.put(pe, AnalyticsQueryController.periodItemMeta(pe).toMetaItem());
            }
        }
        return items;
    }

    private static Map<String, Object> eventDimensionMetaItem(final String dimKey,
                                                              final Map<String, String> colNames) {
        final Map<String, Object> m = new LinkedHashMap<>();
        m.put("uid", dimKey);
        switch (dimKey.toLowerCase(Locale.ROOT)) {
            case "pe" -> {
                m.put("name", "Period");
                m.put("dimensionType", "PERIOD");
            }
            case "ou" -> {
                m.put("name", "Organisation unit");
                m.put("dimensionType", "ORGANISATION_UNIT");
            }
            case "dx" -> {
                m.put("name", "Data");
                m.put("dimensionType", "DATA_X");
            }
            case "eventdate" -> {
                m.put("name", "Event date");
                m.put("dimensionType", "PERIOD");
            }
            case "enrollmentdate" -> {
                m.put("name", "Enrollment date");
                m.put("dimensionType", "PERIOD");
            }
            case "incidentdate" -> {
                m.put("name", "Incident date");
                m.put("dimensionType", "PERIOD");
            }
            default -> {
                m.put("name", colNames.getOrDefault(dimKey, dimKey));
                m.put("dimensionType", "PROGRAM_DATA_ELEMENT");
            }
        }
        return m;
    }

    private static Map<String, String> parseFlatMap(final String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            final JsonNode node = MAPPER.readTree(json);
            if (!node.isObject()) {
                return Map.of();
            }
            final Map<String, String> out = new LinkedHashMap<>();
            node.fields().forEachRemaining(e ->
                    out.put(e.getKey(), e.getValue() == null || e.getValue().isNull()
                            ? "" : e.getValue().asText("")));
            return out;
        } catch (final Exception ex) {
            return Map.of();
        }
    }

    private static Map<String, List<String>> parseDimensions(final List<String> raw) {
        final Map<String, List<String>> out = new LinkedHashMap<>();
        if (raw == null) {
            return out;
        }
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
            final List<String> values = out.computeIfAbsent(key, k -> new ArrayList<>());
            for (final String v : spec.substring(colon + 1).split(";")) {
                final String t = v.trim();
                if (!t.isEmpty()) {
                    values.add(t);
                }
            }
        }
        return out;
    }

    private static void resolveRelativePeriods(final Map<String, List<String>> dims) {
        for (final String dateKey : List.of("pe", "eventDate", "enrollmentDate", "incidentDate")) {
            final List<String> tokens = dims.get(dateKey);
            if (tokens == null || tokens.isEmpty()) {
                continue;
            }
            final List<String> resolved = new ArrayList<>();
            for (final String t : tokens) {
                try {
                    resolved.addAll(RelativePeriodResolver.resolve(t));
                } catch (final IllegalArgumentException ignored) {
                    resolved.add(t);
                }
            }
            dims.put(dateKey, resolved);
            if (!"pe".equals(dateKey)) {
                dims.computeIfAbsent("pe", k -> new ArrayList<>()).addAll(resolved);
            }
        }
    }

    private static List<String> mergeLists(final List<String> a, final List<String> b) {
        final List<String> out = new ArrayList<>();
        if (a != null) {
            out.addAll(a);
        }
        if (b != null) {
            out.addAll(b);
        }
        return out;
    }

    private static void appendIn(final StringBuilder sb, final List<Object> params,
                                 final String column, final List<String> values) {
        if (values == null || values.isEmpty()) {
            return;
        }
        sb.append(" AND ").append(column).append(" IN (");
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append('?');
            params.add(values.get(i));
        }
        sb.append(')');
    }

    private Map<String, Object> buildAggregateBody(final List<String> axes,
                                                   final List<List<Object>> rows,
                                                   final Map<String, List<String>> dims,
                                                   final Map<String, List<String>> flt) {
        final List<String> extraAxes = axes.stream()
                .filter(ax -> !"pe".equals(ax) && !"ou".equals(ax) && !"dx".equals(ax))
                .toList();
        final Map<String, String> extraNames = lookupExtraColumnNames(extraAxes);
        final List<Map<String, Object>> headers = new ArrayList<>();
        for (final String ax : axes) {
            final String label = switch (ax) {
                case "pe" -> "Period";
                case "ou" -> "Organisation unit";
                case "dx" -> "Data";
                default -> extraNames.getOrDefault(ax, ax);
            };
            headers.add(header(ax, label, "TEXT"));
        }
        headers.add(header("value", "Value", "NUMBER"));

        final Map<String, List<String>> byAxis = new LinkedHashMap<>();
        final Set<String> ouIds = new LinkedHashSet<>();
        for (final String ax : axes) {
            final Set<String> values = new LinkedHashSet<>();
            if (dims.get(ax) != null) {
                values.addAll(dims.get(ax));
            }
            final int idx = axes.indexOf(ax);
            for (final List<Object> row : rows) {
                final Object v = row.get(idx);
                if (v != null) {
                    values.add(v.toString());
                }
            }
            byAxis.put(ax, new ArrayList<>(values));
            if ("ou".equals(ax)) {
                ouIds.addAll(values);
            }
        }
        for (final Map.Entry<String, List<String>> e : flt.entrySet()) {
            if (!byAxis.containsKey(e.getKey())) {
                byAxis.put(e.getKey(), new ArrayList<>(new LinkedHashSet<>(e.getValue())));
                if ("ou".equals(e.getKey())) {
                    ouIds.addAll(e.getValue());
                }
            }
        }
        final Map<String, String> ouNames = lookupNames("der.metadata_organisation_unit",
                new ArrayList<>(ouIds));
        final Map<String, Object> items = buildMetaItems(ouNames, extraNames, byAxis);
        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("headers", headers);
        body.put("metaData", Map.of("dimensions", byAxis, "items", items));
        body.put("rows", rows);
        body.put("width", axes.size() + 1);
        body.put("height", rows.size());
        return body;
    }

    /** Maps 101+ Event Layer count probe ({@code GET /api/analytics/events/count/{program}}). */
    @GetMapping("/events/count/{program}")
    public ResponseEntity<Map<String, Object>> eventsCount(
            final Authentication auth,
            @PathVariable("program") final String program,
            @RequestParam(name = "dimension", required = false) final List<String> dimensions,
            @RequestParam(name = "filter", required = false) final List<String> filters,
            @RequestParam(name = "stage", required = false) final String stage,
            @RequestParam(name = "programStage", required = false) final String programStage,
            @RequestParam(name = "startDate", required = false) final String startDate,
            @RequestParam(name = "endDate", required = false) final String endDate) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, List<String>> dims = parseDimensions(dimensions);
        final Map<String, List<String>> flt = parseDimensions(filters);
        resolveRelativePeriods(dims);
        resolveRelativePeriods(flt);
        resolveUserOrgUnits(dims);
        resolveUserOrgUnits(flt);
        final String effStage = stage != null && !stage.isBlank() ? stage : programStage;
        final List<UnifiedEvent> events = loadUnifiedEvents(program, effStage,
                mergeLists(dims.get("ou"), flt.get("ou")),
                mergeLists(dims.get("pe"), flt.get("pe")),
                startDate, endDate);
        return ResponseEntity.ok(Map.of("count", events.size(), "extent", ""));
    }

    /** Maps 101+ Event Layer cluster endpoint ({@code GET /api/analytics/events/cluster/{program}}). */
    @GetMapping("/events/cluster/{program}")
    public ResponseEntity<Map<String, Object>> eventsCluster(
            final Authentication auth,
            @PathVariable("program") final String program,
            @RequestParam(name = "dimension", required = false) final List<String> dimensions,
            @RequestParam(name = "filter", required = false) final List<String> filters,
            @RequestParam(name = "stage", required = false) final String stage,
            @RequestParam(name = "programStage", required = false) final String programStage,
            @RequestParam(name = "startDate", required = false) final String startDate,
            @RequestParam(name = "endDate", required = false) final String endDate) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, List<String>> dims = parseDimensions(dimensions);
        final Map<String, List<String>> flt = parseDimensions(filters);
        resolveRelativePeriods(dims);
        resolveRelativePeriods(flt);
        resolveUserOrgUnits(dims);
        resolveUserOrgUnits(flt);
        final String effStage = stage != null && !stage.isBlank() ? stage : programStage;
        final List<UnifiedEvent> events = loadUnifiedEvents(program, effStage,
                mergeLists(dims.get("ou"), flt.get("ou")),
                mergeLists(dims.get("pe"), flt.get("pe")),
                startDate, endDate);
        final Map<String, OuGeoInfo> ouGeo = lookupOrgUnitGeo(
                events.stream().map(UnifiedEvent::orgUnitUid).toList());
        final Map<String, List<UnifiedEvent>> byOu = new LinkedHashMap<>();
        for (final UnifiedEvent ev : events) {
            byOu.computeIfAbsent(ev.orgUnitUid(), k -> new ArrayList<>()).add(ev);
        }
        final List<Map<String, Object>> headers = List.of(
                queryHeader("count", "Count", "INTEGER"),
                queryHeader("center", "Center", "TEXT"),
                queryHeader("extent", "Extent", "TEXT"),
                queryHeader("points", "Points", "TEXT"));
        final List<List<Object>> rows = new ArrayList<>();
        for (final Map.Entry<String, List<UnifiedEvent>> e : byOu.entrySet()) {
            final OuGeoInfo geo = ouGeo.get(e.getKey());
            if (geo == null || geo.lon.isEmpty() || geo.lat.isEmpty()) {
                continue;
            }
            final String pt = "POINT(" + geo.lon + " " + geo.lat + ")";
            rows.add(List.of(Integer.toString(e.getValue().size()), pt, "", pt));
        }
        return ResponseEntity.ok(Map.of(
                "headers", headers,
                "rows", rows,
                "width", headers.size(),
                "height", rows.size()));
    }

    /** Maps 101+ Enrollment count probe ({@code GET /api/analytics/enrollments/count/{program}}). */
    @GetMapping("/enrollments/count/{program}")
    public ResponseEntity<Map<String, Object>> enrollmentsCount(
            final Authentication auth,
            @PathVariable("program") final String program,
            @RequestParam(name = "dimension", required = false) final List<String> dimensions,
            @RequestParam(name = "filter", required = false) final List<String> filters,
            @RequestParam(name = "startDate", required = false) final String startDate,
            @RequestParam(name = "endDate", required = false) final String endDate) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, List<String>> dims = parseDimensions(dimensions);
        final Map<String, List<String>> flt = parseDimensions(filters);
        resolveRelativePeriods(dims);
        resolveRelativePeriods(flt);
        resolveUserOrgUnits(dims);
        resolveUserOrgUnits(flt);
        final List<UnifiedEnrollment> ens = loadUnifiedEnrollments(program,
                mergeLists(dims.get("ou"), flt.get("ou")),
                mergeLists(dims.get("pe"), flt.get("pe")),
                startDate, endDate);
        return ResponseEntity.ok(Map.of("count", ens.size(), "extent", ""));
    }

    private Map<String, OuGeoInfo> lookupOrgUnitGeo(final List<String> ouUids) {
        final Set<String> distinct = new LinkedHashSet<>(ouUids);
        final Map<String, OuGeoInfo> out = new LinkedHashMap<>();
        if (distinct.isEmpty()) {
            return out;
        }
        try {
            final List<String> list = new ArrayList<>(distinct);
            final StringBuilder ph = new StringBuilder();
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) {
                    ph.append(',');
                }
                ph.append('?');
            }
            jdbc.query(
                    "SELECT dhis2_uid, payload::text AS payload FROM der.metadata_organisation_unit "
                            + "WHERE dhis2_uid IN (" + ph + ")",
                    rs -> {
                        try {
                            final JsonNode payload = MAPPER.readTree(rs.getString("payload"));
                            final String code = payload.path("code").asText("");
                            final JsonNode geom = payload.path("geometry");
                            String lon = "";
                            String lat = "";
                            String geomStr = "";
                            if (geom != null && geom.isObject()) {
                                geomStr = geom.toString();
                                if ("Point".equals(geom.path("type").asText(""))) {
                                    final JsonNode c = geom.path("coordinates");
                                    if (c.isArray() && c.size() >= 2) {
                                        lon = c.get(0).asText("");
                                        lat = c.get(1).asText("");
                                    }
                                }
                            }
                            out.put(rs.getString("dhis2_uid"), new OuGeoInfo(lon, lat, code, geomStr));
                        } catch (final Exception ignored) {
                            // skip malformed
                        }
                    }, list.toArray());
        } catch (final RuntimeException ignored) {
            // mock tests
        }
        return out;
    }

    private record OuGeoInfo(String lon, String lat, String code, String geometryJson) { }

    private static Map<String, Object> queryHeader(final String name, final String column,
                                                   final String valueType) {
        final Map<String, Object> m = header(name, column, valueType);
        m.put("meta", false);
        return m;
    }

    private static Map<String, Object> header(final String name, final String column,
                                              final String valueType) {
        final Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("column", column);
        m.put("valueType", valueType);
        m.put("type", switch (valueType.toUpperCase(Locale.ROOT)) {
            case "NUMBER" -> "java.lang.Double";
            case "DATE", "DATETIME" -> "java.util.Date";
            default -> "java.lang.String";
        });
        m.put("hidden", false);
        m.put("meta", !"NUMBER".equalsIgnoreCase(valueType));
        return m;
    }

    private record UnifiedEvent(String eventUid, String programStageUid, String orgUnitUid,
                                String occurredAt, String periodYm, String status,
                                Map<String, String> dataValues) { }

    private record UnifiedEnrollment(String enrollmentUid, String teiUid, String orgUnitUid,
                                     String enrollmentDate, String incidentDate, String periodYm,
                                     String status, Map<String, String> attributes) { }
}
