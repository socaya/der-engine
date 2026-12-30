package ug.ac.mak.der.integration.dhis2.emulator;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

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
import ug.ac.mak.der.security.EdgeUserPrincipal;

/**
 * DHIS2 2.41–2.44 Aggregate DataSet Form, Metadata Bundle, Template ValueSet,
 * and Data Approval Metadata endpoints:
 * <ul>
 *   <li>{@code GET /api/dataSets/{uid}/metadata} — single-call dataset dependency bundle</li>
 *   <li>{@code GET /api/dataSets/{uid}/form} — structured section/field form definition</li>
 *   <li>{@code GET /api/dataSets/{uid}/dataValueSet} — pre-populated dataset grid values</li>
 *   <li>{@code GET /api/dataApprovalLevels} &amp; {@code /{uid}} — required by Data Visualizer &amp; Approvals</li>
 *   <li>{@code GET /api/dataApprovalWorkflows} &amp; {@code /{uid}}</li>
 * </ul>
 */
@RestController
@RequestMapping(path = "/api", produces = MediaType.APPLICATION_JSON_VALUE)
public class DataSetFormController {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final MetadataMirrorRepository mirror;
    private final AggregateDataValueRepository values;
    private final JdbcTemplate jdbc;

    public DataSetFormController(final MetadataMirrorRepository mirror,
                                 final AggregateDataValueRepository values,
                                 final JdbcTemplate jdbc) {
        this.mirror = Objects.requireNonNull(mirror, "mirror");
        this.values = Objects.requireNonNull(values, "values");
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @GetMapping("/dataSets/{uid}/metadata")
    public ResponseEntity<Map<String, Object>> dataSetMetadata(
            final Authentication auth,
            @PathVariable("uid") final String uid) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final MirroredDataSet ds = findDataSet(uid);
        if (ds == null) {
            return ResponseEntity.notFound().build();
        }
        final JsonNode dsNode = ds.payload();
        final Set<String> deUids = new LinkedHashSet<>();
        final Set<String> ccUids = new LinkedHashSet<>();
        final Set<String> osUids = new LinkedHashSet<>();

        if (dsNode.has("dataSetElements") && dsNode.get("dataSetElements").isArray()) {
            for (final JsonNode dse : dsNode.get("dataSetElements")) {
                final String deId = dse.path("dataElement").path("id").asText("");
                if (!deId.isEmpty()) {
                    deUids.add(deId);
                }
                final String ccId = dse.path("categoryCombo").path("id").asText("");
                if (!ccId.isEmpty()) {
                    ccUids.add(ccId);
                }
            }
        }
        if (dsNode.has("categoryCombo")) {
            final String dsCc = dsNode.path("categoryCombo").path("id").asText("");
            if (!dsCc.isEmpty()) {
                ccUids.add(dsCc);
            }
        }

        final List<JsonNode> dataElements = new ArrayList<>();
        for (final MirroredDataElement de : mirror.findAllDataElements()) {
            if (!deUids.contains(de.dhis2Uid())) {
                continue;
            }
            dataElements.add(de.payload());
            final String ccId = de.payload().path("categoryCombo").path("id").asText("");
            if (!ccId.isEmpty()) {
                ccUids.add(ccId);
            }
            final String osId = de.payload().path("optionSet").path("id").asText("");
            if (!osId.isEmpty()) {
                osUids.add(osId);
            }
        }

        final List<JsonNode> categoryCombos = loadCatalogByIds("categoryCombos", ccUids);
        final List<JsonNode> optionSets = loadCatalogByIds("optionSets", osUids);
        final List<JsonNode> cocs = loadCocsForCombos(ccUids);
        final List<JsonNode> options = new ArrayList<>();
        for (final JsonNode os : optionSets) {
            final JsonNode opts = os.get("options");
            if (opts != null && opts.isArray()) {
                opts.forEach(options::add);
            }
        }
        final Map<String, Object> bundle = new LinkedHashMap<>();
        bundle.put("dataSets", List.of(dsNode));
        bundle.put("dataElements", dataElements);
        bundle.put("categoryCombos", categoryCombos);
        bundle.put("categoryOptionCombos", cocs);
        bundle.put("categories", loadCatalogResource("categories"));
        bundle.put("categoryOptions", loadCatalogResource("categoryOptions"));
        bundle.put("optionSets", optionSets);
        bundle.put("options", options);
        bundle.put("sections", dsNode.has("sections") ? dsNode.get("sections") : List.of());
        bundle.put("indicators", dsNode.has("indicators") ? dsNode.get("indicators") : List.of());
        if (dsNode.has("dataEntryForm") && dsNode.get("dataEntryForm").hasNonNull("id")) {
            bundle.put("dataEntryForms", loadCatalogByIds("dataEntryForms",
                    Set.of(dsNode.get("dataEntryForm").path("id").asText())));
        } else {
            bundle.put("dataEntryForms", List.of());
        }
        return ResponseEntity.ok(bundle);
    }

    @GetMapping("/dataSets/{uid}/form")
    public ResponseEntity<Map<String, Object>> dataSetForm(
            final Authentication auth,
            @PathVariable("uid") final String uid,
            @RequestParam(name = "ou", required = false) final String orgUnit,
            @RequestParam(name = "pe", required = false) final String period) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final MirroredDataSet ds = findDataSet(uid);
        if (ds == null) {
            return ResponseEntity.notFound().build();
        }
        final JsonNode dsNode = ds.payload();
        final Map<String, MirroredDataElement> deById = new LinkedHashMap<>();
        for (final MirroredDataElement de : mirror.findAllDataElements()) {
            deById.put(de.dhis2Uid(), de);
        }
        final Map<String, String> existingValues = new LinkedHashMap<>();
        if (orgUnit != null && !orgUnit.isBlank() && period != null && !period.isBlank()) {
            for (final AggregateDataValue v : values.findByFilter(orgUnit, period, 1000)) {
                existingValues.put(v.dataElementUid() + ":" + v.categoryOptionComboUid(), v.valueText());
            }
        }

        final Map<String, List<JsonNode>> cocsByCombo = loadCocsByComboMap();
        final List<Map<String, Object>> groups = new ArrayList<>();
        if (dsNode.has("sections") && dsNode.get("sections").isArray() && !dsNode.get("sections").isEmpty()) {
            for (final JsonNode sec : dsNode.get("sections")) {
                final List<Map<String, Object>> fields = new ArrayList<>();
                if (sec.has("dataElements") && sec.get("dataElements").isArray()) {
                    for (final JsonNode deRef : sec.get("dataElements")) {
                        final String deId = deRef.path("id").asText("");
                        if (!deId.isEmpty()) {
                            fields.addAll(buildFormFields(deId, deById.get(deId), cocsByCombo, existingValues));
                        }
                    }
                }
                final Map<String, Object> grp = new LinkedHashMap<>();
                grp.put("label", sec.path("displayName").asText(sec.path("name").asText("Section")));
                grp.put("fields", fields);
                groups.add(grp);
            }
        } else {
            final List<Map<String, Object>> fields = new ArrayList<>();
            if (dsNode.has("dataSetElements") && dsNode.get("dataSetElements").isArray()) {
                for (final JsonNode dse : dsNode.get("dataSetElements")) {
                    final String deId = dse.path("dataElement").path("id").asText("");
                    if (!deId.isEmpty()) {
                        fields.addAll(buildFormFields(deId, deById.get(deId), cocsByCombo, existingValues));
                    }
                }
            }
            groups.add(Map.of("label", ds.displayName(), "fields", fields));
        }

        final Map<String, Object> form = new LinkedHashMap<>();
        form.put("label", ds.displayName());
        form.put("options", Map.of(
                "periodType", ds.periodType() == null ? "Monthly" : ds.periodType(),
                "openFuturePeriods", dsNode.path("openFuturePeriods").asInt(0),
                "expiryDays", dsNode.path("expiryDays").asInt(0)));
        form.put("groups", groups);
        return ResponseEntity.ok(form);
    }

    @GetMapping("/dataSets/{uid}/dataValueSet")
    public ResponseEntity<Map<String, Object>> dataSetValueSet(
            final Authentication auth,
            @PathVariable("uid") final String uid,
            @RequestParam(name = "orgUnit", required = false) final String orgUnit,
            @RequestParam(name = "period", required = false) final String period) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final MirroredDataSet ds = findDataSet(uid);
        if (ds == null) {
            return ResponseEntity.notFound().build();
        }
        final List<Map<String, Object>> dataValues = new ArrayList<>();
        if (orgUnit != null && !orgUnit.isBlank() && period != null && !period.isBlank()) {
            for (final AggregateDataValue v : values.findByFilter(orgUnit, period, 1000)) {
                if (v.dataSetUid() != null && !v.dataSetUid().isBlank() && !uid.equals(v.dataSetUid())) {
                    continue;
                }
                final Map<String, Object> row = new LinkedHashMap<>();
                row.put("dataElement", v.dataElementUid());
                row.put("period", v.periodIso());
                row.put("orgUnit", v.orgUnitUid());
                row.put("categoryOptionCombo", v.categoryOptionComboUid());
                row.put("attributeOptionCombo", v.attributeOptionComboUid());
                row.put("value", v.valueText());
                dataValues.add(row);
            }
        }
        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("dataSet", uid);
        if (orgUnit != null && !orgUnit.isBlank()) {
            body.put("orgUnit", orgUnit);
        }
        if (period != null && !period.isBlank()) {
            body.put("period", period);
        }
        body.put("dataValues", dataValues);
        return ResponseEntity.ok(body);
    }

    // ---- Data Approval Levels & Workflows (Data Visualizer, Data Approval) ----

    @GetMapping("/dataApprovalLevels")
    public ResponseEntity<Map<String, Object>> listApprovalLevels(
            final Authentication auth,
            @RequestParam(name = "fields", required = false) final String fields,
            @RequestParam(name = "filter", required = false) final List<String> filters,
            @RequestParam(name = "order", required = false) final List<String> order,
            @RequestParam(name = "paging", defaultValue = "true") final boolean paging,
            @RequestParam(name = "page", defaultValue = "1") final int page,
            @RequestParam(name = "pageSize", defaultValue = "50") final int pageSize) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        List<JsonNode> rows = loadCatalogResource("dataApprovalLevels");
        rows = MetadataFilterEngine.filter(rows, filters, "AND", null);
        rows = MetadataFilterEngine.sort(rows, order);
        rows = MetadataFilterEngine.postProcess(rows, fields);
        return ResponseEntity.ok(MetadataFilterEngine.paginate(
                "dataApprovalLevels", rows, paging, page, pageSize));
    }

    @GetMapping("/dataApprovalLevels/{uid}")
    public ResponseEntity<JsonNode> approvalLevelByUid(
            final Authentication auth,
            @PathVariable("uid") final String uid,
            @RequestParam(name = "fields", required = false) final String fields) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final JsonNode found = loadCatalogSingle("dataApprovalLevels", uid);
        return found == null ? ResponseEntity.notFound().build()
                : ResponseEntity.ok(MetadataFilterEngine.postProcessSingle(found, fields));
    }

    @GetMapping("/dataApprovalWorkflows")
    public ResponseEntity<Map<String, Object>> listApprovalWorkflows(
            final Authentication auth,
            @RequestParam(name = "fields", required = false) final String fields,
            @RequestParam(name = "filter", required = false) final List<String> filters,
            @RequestParam(name = "order", required = false) final List<String> order,
            @RequestParam(name = "paging", defaultValue = "true") final boolean paging,
            @RequestParam(name = "page", defaultValue = "1") final int page,
            @RequestParam(name = "pageSize", defaultValue = "50") final int pageSize) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        List<JsonNode> rows = loadCatalogResource("dataApprovalWorkflows");
        rows = MetadataFilterEngine.filter(rows, filters, "AND", null);
        rows = MetadataFilterEngine.sort(rows, order);
        rows = MetadataFilterEngine.postProcess(rows, fields);
        return ResponseEntity.ok(MetadataFilterEngine.paginate(
                "dataApprovalWorkflows", rows, paging, page, pageSize));
    }

    @GetMapping("/dataApprovalWorkflows/{uid}")
    public ResponseEntity<JsonNode> approvalWorkflowByUid(
            final Authentication auth,
            @PathVariable("uid") final String uid,
            @RequestParam(name = "fields", required = false) final String fields) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final JsonNode found = loadCatalogSingle("dataApprovalWorkflows", uid);
        return found == null ? ResponseEntity.notFound().build()
                : ResponseEntity.ok(MetadataFilterEngine.postProcessSingle(found, fields));
    }

    // ---- helpers ----

    private MirroredDataSet findDataSet(final String uid) {
        for (final MirroredDataSet ds : mirror.findAllDataSets()) {
            if (uid.equals(ds.dhis2Uid())) {
                return ds;
            }
        }
        return null;
    }

    private static List<Map<String, Object>> buildFormFields(
            final String deId,
            final MirroredDataElement de,
            final Map<String, List<JsonNode>> cocsByCombo,
            final Map<String, String> existingValues) {
        final String ccId = de != null ? de.payload().path("categoryCombo").path("id").asText("") : "";
        final List<JsonNode> cocs = cocsByCombo.getOrDefault(ccId, List.of());
        if (cocs.isEmpty()) {
            return List.of(buildFormField(deId, de, AggregateDataValue.DEFAULT_COC, null, existingValues));
        }
        final List<Map<String, Object>> out = new ArrayList<>(cocs.size());
        for (final JsonNode coc : cocs) {
            final String cocId = coc.path("id").asText(AggregateDataValue.DEFAULT_COC);
            final String cocName = coc.path("displayName").asText(coc.path("name").asText(""));
            final String suffix = "default".equalsIgnoreCase(cocName) || cocName.isBlank() ? null : cocName;
            out.add(buildFormField(deId, de, cocId, suffix, existingValues));
        }
        return out;
    }

    private static Map<String, Object> buildFormField(final String deId,
                                                      final MirroredDataElement de,
                                                      final String cocId,
                                                      final String cocLabel,
                                                      final Map<String, String> existingValues) {
        final Map<String, Object> f = new LinkedHashMap<>();
        f.put("dataElement", deId);
        f.put("categoryOptionCombo", cocId);
        final String baseLabel = de != null ? de.displayName() : deId;
        f.put("label", cocLabel == null ? baseLabel : baseLabel + " (" + cocLabel + ")");
        f.put("type", de != null && de.valueType() != null ? de.valueType() : "NUMBER");
        if (de != null && de.payload().has("optionSet") && de.payload().get("optionSet").hasNonNull("id")) {
            f.put("optionSet", de.payload().get("optionSet").path("id").asText());
        }
        final String existing = existingValues.get(deId + ":" + cocId);
        if (existing != null) {
            f.put("value", existing);
        }
        return f;
    }

    private Map<String, List<JsonNode>> loadCocsByComboMap() {
        final Map<String, List<JsonNode>> out = new LinkedHashMap<>();
        try {
            final List<String> rows = jdbc.queryForList(
                    "SELECT payload::text FROM der.metadata_category_option_combo ORDER BY display_name",
                    String.class);
            for (final String r : rows) {
                final JsonNode n = MAPPER.readTree(r);
                final String ccId = n.path("categoryCombo").path("id").asText("");
                if (!ccId.isEmpty()) {
                    out.computeIfAbsent(ccId, k -> new ArrayList<>()).add(n);
                }
            }
        } catch (final Exception ignored) {
            // mock tests
        }
        return out;
    }

    private List<JsonNode> loadCocsForCombos(final Set<String> ccUids) {
        final List<JsonNode> out = new ArrayList<>();
        if (ccUids.isEmpty()) {
            return out;
        }
        final Map<String, List<JsonNode>> byCombo = loadCocsByComboMap();
        for (final String ccId : ccUids) {
            out.addAll(byCombo.getOrDefault(ccId, List.of()));
        }
        return out;
    }

    private List<JsonNode> loadCatalogResource(final String resource) {
        final List<JsonNode> out = new ArrayList<>();
        try {
            final List<String> rows = jdbc.queryForList(
                    "SELECT payload::text FROM der.metadata_catalog_item "
                            + "WHERE resource = ? ORDER BY coalesce(display_name, dhis2_uid)",
                    String.class, resource);
            for (final String r : rows) {
                out.add(MAPPER.readTree(r));
            }
        } catch (final Exception ignored) {
            // Unseeded catalog or mocked JdbcTemplate.
        }
        return out;
    }

    private JsonNode loadCatalogSingle(final String resource, final String uid) {
        try {
            final String raw = jdbc.queryForObject(
                    "SELECT payload::text FROM der.metadata_catalog_item "
                            + "WHERE resource = ? AND dhis2_uid = ?",
                    String.class, resource, uid);
            return raw == null ? null : MAPPER.readTree(raw);
        } catch (final Exception ignored) {
            return null;
        }
    }

    private List<JsonNode> loadCatalogByIds(final String resource, final Set<String> uids) {
        if (uids.isEmpty()) {
            return List.of();
        }
        final List<JsonNode> out = new ArrayList<>();
        for (final String id : uids) {
            final JsonNode n = loadCatalogSingle(resource, id);
            if (n != null) {
                out.add(n);
            }
        }
        return out;
    }
}
