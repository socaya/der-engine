package ug.ac.mak.der.integration.dhis2.emulator;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ug.ac.mak.der.data.aggregate.AggregateDataValue;
import ug.ac.mak.der.data.aggregate.AggregateDataValueRepository;
import ug.ac.mak.der.metadata.MetadataMirrorRepository;
import ug.ac.mak.der.metadata.MirroredDataElement;
import ug.ac.mak.der.metadata.MirroredDataSet;
import ug.ac.mak.der.metadata.MirroredOrganisationUnit;
import ug.ac.mak.der.security.EdgeUserPrincipal;

/**
 * Official DHIS2 Reports App endpoints:
 * <ul>
 *   <li>{@code GET /api/dataSetReport} — Data Set Report grids</li>
 *   <li>{@code GET /api/orgUnitAnalytics} — Organisation Unit Distribution Report</li>
 *   <li>{@code GET /api/reports/{uid}/data} — Standard Report data payload</li>
 * </ul>
 */
@RestController
@RequestMapping(path = "/api", produces = MediaType.APPLICATION_JSON_VALUE)
public class ReportsApiController {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final MetadataMirrorRepository mirror;
    private final AggregateDataValueRepository values;
    private final JdbcTemplate jdbc;

    public ReportsApiController(final MetadataMirrorRepository mirror,
                                final AggregateDataValueRepository values,
                                final JdbcTemplate jdbc) {
        this.mirror = Objects.requireNonNull(mirror, "mirror");
        this.values = Objects.requireNonNull(values, "values");
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    /** Reports App — Data Set Report ({@code GET /api/dataSetReport?ds=...&pe=...&ou=...}). */
    @GetMapping("/dataSetReport")
    public ResponseEntity<List<Map<String, Object>>> dataSetReport(
            final Authentication auth,
            @RequestParam(name = "ds", required = false) final String dataSetUid,
            @RequestParam(name = "pe", required = false) final String period,
            @RequestParam(name = "ou", required = false) final String orgUnit) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final String title = dataSetUid == null ? "Data Set Report"
                : mirror.findDataSet(dataSetUid).map(MirroredDataSet::displayName).orElse(dataSetUid);
        final String ouName = orgUnit == null ? ""
                : mirror.findOrganisationUnit(orgUnit).map(MirroredOrganisationUnit::displayName).orElse(orgUnit);
        final Map<String, String> deNames = new LinkedHashMap<>();
        for (final MirroredDataElement de : mirror.findAllDataElements()) {
            deNames.put(de.dhis2Uid(), de.displayName());
        }
        final List<AggregateDataValue> rows = values.findByFilter(orgUnit, period, 500);
        final List<List<Object>> gridRows = new ArrayList<>();
        for (final AggregateDataValue v : rows) {
            if (dataSetUid != null && !dataSetUid.isBlank()
                    && v.dataSetUid() != null && !v.dataSetUid().isBlank()
                    && !dataSetUid.equals(v.dataSetUid())) {
                continue;
            }
            gridRows.add(List.of(
                    deNames.getOrDefault(v.dataElementUid(), v.dataElementUid()),
                    v.valueText() == null ? "" : v.valueText()));
        }
        final Map<String, Object> grid = new LinkedHashMap<>();
        grid.put("title", title);
        grid.put("subtitle", (ouName.isEmpty() ? "" : ouName + " - ")
                + (period == null ? "" : AnalyticsQueryController.formatPeriodName(period)));
        grid.put("headers", List.of(
                Map.of("name", "Data element", "column", "Data element", "type", "java.lang.String", "hidden", false, "meta", true),
                Map.of("name", "Value", "column", "Value", "type", "java.lang.Double", "hidden", false, "meta", false)));
        grid.put("width", 2);
        grid.put("height", gridRows.size());
        grid.put("rows", gridRows);
        return ResponseEntity.ok(List.of(grid));
    }

    /** Reports App — Organisation Unit Distribution Report ({@code GET /api/orgUnitAnalytics?ou=...&ougs=...}). */
    @GetMapping("/orgUnitAnalytics")
    public ResponseEntity<Map<String, Object>> orgUnitAnalytics(
            final Authentication auth,
            @RequestParam(name = "ou", required = false) final String orgUnitParam,
            @RequestParam(name = "ougs", required = false) final String groupSetParam) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final List<MirroredOrganisationUnit> allOus = mirror.findAllOrganisationUnits();
        final List<String> roots = orgUnitParam == null || orgUnitParam.isBlank()
                ? List.of() : List.of(orgUnitParam.split(";"));

        // Collect groups from requested group set (or all mirrored groups)
        final List<Map<String, String>> groups = loadGroupsForGroupSet(groupSetParam);
        final List<Map<String, Object>> headers = new ArrayList<>();
        headers.add(Map.of("name", "ou", "column", "Organisation unit",
                "type", "java.lang.String", "hidden", false, "meta", true));
        for (final Map<String, String> g : groups) {
            headers.add(Map.of("name", g.get("id"), "column", g.get("name"),
                    "type", "java.lang.Integer", "hidden", false, "meta", false));
        }
        headers.add(Map.of("name", "total", "column", "Total",
                "type", "java.lang.Integer", "hidden", false, "meta", false));

        final Map<String, java.util.Set<String>> groupMembers = loadGroupMemberships();
        final List<List<Object>> gridRows = new ArrayList<>();
        final List<MirroredOrganisationUnit> targetParents = roots.isEmpty()
                ? allOus.stream().limit(20).toList()
                : allOus.stream().filter(ou -> roots.contains(ou.dhis2Uid())).toList();
        for (final MirroredOrganisationUnit parent : targetParents) {
            final String prefix = parent.path() == null ? null : parent.path() + "/";
            final List<MirroredOrganisationUnit> subtree = allOus.stream()
                    .filter(o -> parent.dhis2Uid().equals(o.dhis2Uid())
                            || (prefix != null && o.path() != null && o.path().startsWith(prefix)))
                    .toList();
            final List<Object> row = new ArrayList<>();
            row.add(parent.displayName());
            for (final Map<String, String> g : groups) {
                final String gid = g.get("id");
                final java.util.Set<String> reverseMembers = groupMembers.getOrDefault(gid, java.util.Set.of());
                long cnt = 0;
                for (final MirroredOrganisationUnit o : subtree) {
                    if (reverseMembers.contains(o.dhis2Uid())) {
                        cnt++;
                        continue;
                    }
                    final JsonNode ogs = o.payload().get("organisationUnitGroups");
                    if (ogs != null && ogs.isArray()) {
                        for (final JsonNode gn : ogs) {
                            if (gid.equals(gn.path("id").asText(""))) {
                                cnt++;
                                break;
                            }
                        }
                    }
                }
                row.add(cnt);
            }
            row.add((long) subtree.size());
            gridRows.add(row);
        }
        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", "Organisation unit distribution");
        body.put("headers", headers);
        body.put("width", headers.size());
        body.put("height", gridRows.size());
        body.put("rows", gridRows);
        return ResponseEntity.ok(body);
    }

    /** Reports App — Standard Report data endpoint ({@code GET /api/reports/{uid}/data}). */
    @GetMapping("/reports/{uid}/data")
    public ResponseEntity<Map<String, Object>> reportData(
            final Authentication auth,
            @PathVariable("uid") final String uid,
            @RequestParam(name = "pe", required = false) final String period,
            @RequestParam(name = "ou", required = false) final String orgUnit) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, Object> reportObj = loadReportDefinition(uid);
        final Map<String, String> deNames = new LinkedHashMap<>();
        for (final MirroredDataElement de : mirror.findAllDataElements()) {
            deNames.put(de.dhis2Uid(), de.displayName());
        }
        final List<AggregateDataValue> rows = values.findByFilter(orgUnit, period, 2000);
        final List<Map<String, Object>> dataRows = new ArrayList<>(rows.size());
        for (final AggregateDataValue v : rows) {
            final Map<String, Object> row = new LinkedHashMap<>();
            row.put("dataElement", v.dataElementUid());
            row.put("dataElementName", deNames.getOrDefault(v.dataElementUid(), v.dataElementUid()));
            row.put("period", v.periodIso());
            row.put("orgUnit", v.orgUnitUid());
            row.put("categoryOptionCombo", v.categoryOptionComboUid());
            row.put("value", v.valueText() == null ? "" : v.valueText());
            dataRows.add(row);
        }
        final Map<String, Object> out = new LinkedHashMap<>();
        out.put("report", reportObj);
        out.put("periods", period == null ? List.of() : List.of(period));
        out.put("organisationUnits", orgUnit == null ? List.of()
                : mirror.findOrganisationUnit(orgUnit)
                        .map(ou -> List.<Object>of(ou.payload()))
                        .orElse(List.of()));
        out.put("data", dataRows);
        return ResponseEntity.ok(out);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> loadReportDefinition(final String uid) {
        try {
            final String raw = jdbc.queryForObject(
                    "SELECT payload::text FROM der.metadata_artifact "
                            + "WHERE resource = 'reports' AND uid = ?",
                    String.class, uid);
            if (raw != null) {
                return MAPPER.readValue(raw, Map.class);
            }
        } catch (final Exception ignored) {
            // fall through to default descriptor
        }
        return Map.of("id", uid);
    }

    private Map<String, java.util.Set<String>> loadGroupMemberships() {
        final Map<String, java.util.Set<String>> out = new LinkedHashMap<>();
        try {
            final List<String> rows = jdbc.queryForList(
                    "SELECT payload::text FROM der.metadata_catalog_item "
                            + "WHERE resource = 'organisationUnitGroups'",
                    String.class);
            for (final String r : rows) {
                final JsonNode g = MAPPER.readTree(r);
                final String gid = g.path("id").asText("");
                final JsonNode ous = g.get("organisationUnits");
                if (!gid.isEmpty() && ous != null && ous.isArray()) {
                    final java.util.Set<String> set = new java.util.LinkedHashSet<>();
                    for (final JsonNode o : ous) {
                        final String oid = o.path("id").asText("");
                        if (!oid.isEmpty()) {
                            set.add(oid);
                        }
                    }
                    out.put(gid, set);
                }
            }
        } catch (final Exception ignored) {
            // mock tests
        }
        return out;
    }

    private List<Map<String, String>> loadGroupsForGroupSet(final String groupSetUid) {
        final List<Map<String, String>> out = new ArrayList<>();
        final Map<String, String> allGroupNames = new LinkedHashMap<>();
        try {
            jdbc.query(
                    "SELECT dhis2_uid, display_name FROM der.metadata_catalog_item "
                            + "WHERE resource = 'organisationUnitGroups' ORDER BY display_name",
                    rs -> {
                        allGroupNames.put(rs.getString("dhis2_uid"), rs.getString("display_name"));
                    });
        } catch (final Exception ignored) {
            // mock tests
        }
        try {
            if (groupSetUid != null && !groupSetUid.isBlank()) {
                for (final String gsUid : groupSetUid.split("[;,]")) {
                    final String trimmed = gsUid.trim();
                    if (trimmed.isEmpty()) {
                        continue;
                    }
                    final String raw = jdbc.queryForObject(
                            "SELECT payload::text FROM der.metadata_catalog_item "
                                    + "WHERE resource = 'organisationUnitGroupSets' AND dhis2_uid = ?",
                            String.class, trimmed);
                    if (raw != null) {
                        final JsonNode gs = MAPPER.readTree(raw);
                        final JsonNode groups = gs.get("organisationUnitGroups");
                        if (groups != null && groups.isArray()) {
                            for (final JsonNode g : groups) {
                                final String id = g.path("id").asText("");
                                final String name = g.path("displayName").asText(
                                        g.path("name").asText(allGroupNames.getOrDefault(id, id)));
                                if (!id.isEmpty()) {
                                    out.add(Map.of("id", id, "name", name));
                                }
                            }
                        }
                    }
                }
            } else {
                allGroupNames.forEach((id, name) -> out.add(Map.of("id", id, "name", name)));
            }
        } catch (final Exception ignored) {
            // fall through with collected list
        }
        return out;
    }
}
