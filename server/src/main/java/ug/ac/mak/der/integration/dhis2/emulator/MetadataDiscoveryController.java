package ug.ac.mak.der.integration.dhis2.emulator;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ug.ac.mak.der.metadata.MetadataMirrorRepository;
import ug.ac.mak.der.metadata.MirroredDataElement;
import ug.ac.mak.der.metadata.MirroredDataSet;
import ug.ac.mak.der.metadata.MirroredOrganisationUnit;
import ug.ac.mak.der.metadata.MirroredProgram;
import ug.ac.mak.der.metadata.organisation.EdgeOrgUnitBinding;
import ug.ac.mak.der.metadata.organisation.OrgUnitBindingService;
import ug.ac.mak.der.security.EdgeUserPrincipal;

/**
 * DHIS2 cross-app metadata discovery & utility endpoints required by official
 * DHIS2 core apps:
 *
 * <ul>
 *   <li>{@code GET /api/dataItems} — unified Data Dimension picker for Data Visualizer &amp; Maps</li>
 *   <li>{@code GET /api/dataElementOperands} — disaggregated DE.COC picker for Data Visualizer, Maps &amp; Data Entry</li>
 *   <li>{@code GET /api/programDataElements} — event data items picker for Data Visualizer, Maps &amp; Line Listing</li>
 *   <li>{@code GET /api/programs/orgUnits} — program → orgUnit UID map for Capture App</li>
 *   <li>{@code GET /api/system/id} — DHIS2 11-char UID generator for Capture, Maintenance &amp; Import/Export</li>
 *   <li>{@code GET /api/icons} &amp; {@code GET /api/icons/{key}/icon.svg} — icon registry for Capture, Maintenance &amp; Maps</li>
 *   <li>{@code GET /api/metadata} &amp; {@code POST /api/metadata} — metadata export/import for Import/Export &amp; Maintenance</li>
 * </ul>
 */
@RestController
@RequestMapping(path = "/api", produces = MediaType.APPLICATION_JSON_VALUE)
public class MetadataDiscoveryController {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final char[] UID_ALPHABET =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789".toCharArray();
    private static final SecureRandom RNG = new SecureRandom();

    private static final List<String> BUILTIN_ICONS = List.of(
            "hospital_positive", "hospital_negative", "clinic_positive", "clinic_negative",
            "child_program_positive", "antenatal_care_positive", "immunization_positive",
            "malaria_outbreak_positive", "tuberculosis_positive", "hiv_self_test_positive",
            "blood_pressure_monitor_positive", "doctor_male_positive", "doctor_female_positive",
            "nurse_positive", "person_positive", "people_positive", "pregnant_positive",
            "baby_female_0203m_positive", "medicines_positive", "syringe_positive",
            "microscope_positive", "clinical_fe_positive", "ambulatory_clinic_positive",
            "community_meeting_positive", "home_positive", "register_book_positive",
            "observation_positive", "referral_positive", "default_positive");

    private final MetadataMirrorRepository mirror;
    private final JdbcTemplate jdbc;
    private final org.springframework.beans.factory.ObjectProvider<OrgUnitBindingService> bindingProvider;

    public MetadataDiscoveryController(
            final MetadataMirrorRepository mirror,
            final JdbcTemplate jdbc,
            final org.springframework.beans.factory.ObjectProvider<OrgUnitBindingService> bindingProvider) {
        this.mirror = Objects.requireNonNull(mirror, "mirror");
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.bindingProvider = bindingProvider;
    }

    // ---- /api/dataItems (Data Visualizer, Maps, Dashboard) ----

    @GetMapping("/dataItems")
    public ResponseEntity<Map<String, Object>> dataItems(
            final Authentication auth,
            @RequestParam(name = "fields", required = false) final String fields,
            @RequestParam(name = "filter", required = false) final List<String> filters,
            @RequestParam(name = "rootJunction", required = false) final String rootJunction,
            @RequestParam(name = "query", required = false) final String query,
            @RequestParam(name = "order", required = false) final List<String> order,
            @RequestParam(name = "paging", defaultValue = "true") final boolean paging,
            @RequestParam(name = "page", defaultValue = "1") final int page,
            @RequestParam(name = "pageSize", defaultValue = "50") final int pageSize) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final List<JsonNode> items = new ArrayList<>();
        final Map<String, MirroredDataElement> deById = new LinkedHashMap<>();
        final Map<String, List<String>> deGroupsByDe = loadGroupMemberships("dataElementGroups", "dataElements");
        final Map<String, List<String>> indGroupsByInd = loadGroupMemberships("indicatorGroups", "indicators");

        // 1. Aggregate Data Elements
        for (final MirroredDataElement de : mirror.findAllDataElements()) {
            deById.put(de.dhis2Uid(), de);
            if ("TRACKER".equalsIgnoreCase(de.domainType())) {
                continue;
            }
            final ObjectNode n = MAPPER.createObjectNode();
            n.put("id", de.dhis2Uid());
            n.put("dimensionItem", de.dhis2Uid());
            n.put("dimensionItemType", "DATA_ELEMENT");
            n.put("name", de.displayName());
            n.put("displayName", de.displayName());
            n.put("shortName", de.payload().path("shortName").asText(de.displayName()));
            n.put("displayShortName", de.payload().path("displayShortName").asText(de.displayName()));
            n.put("valueType", de.valueType() == null ? "NUMBER" : de.valueType());
            n.put("aggregationType", de.payload().path("aggregationType").asText("SUM"));
            if (de.payload().has("code")) {
                n.set("code", de.payload().get("code"));
            }
            final String optSetId = de.payload().path("optionSet").path("id").asText("");
            if (!optSetId.isEmpty()) {
                n.put("optionSetId", optSetId);
            }
            attachGroupRefs(n, "dataElementGroups", deGroupsByDe.get(de.dhis2Uid()));
            items.add(n);
        }

        // 2. Indicators (from metadata_catalog_item)
        for (final JsonNode ind : readCatalog("indicators")) {
            final ObjectNode n = MAPPER.createObjectNode();
            final String id = ind.path("id").asText("");
            final String name = ind.path("displayName").asText(ind.path("name").asText(id));
            n.put("id", id);
            n.put("dimensionItem", id);
            n.put("dimensionItemType", "INDICATOR");
            n.put("name", name);
            n.put("displayName", name);
            n.put("shortName", ind.path("shortName").asText(name));
            n.put("displayShortName", ind.path("displayShortName").asText(name));
            n.put("valueType", "NUMBER");
            attachGroupRefs(n, "indicatorGroups", indGroupsByInd.get(id));
            items.add(n);
        }

        // 3. Program Indicators (from metadata_catalog_item)
        for (final JsonNode pi : readCatalog("programIndicators")) {
            final ObjectNode n = MAPPER.createObjectNode();
            final String id = pi.path("id").asText("");
            final String name = pi.path("displayName").asText(pi.path("name").asText(id));
            n.put("id", id);
            n.put("dimensionItem", id);
            n.put("dimensionItemType", "PROGRAM_INDICATOR");
            n.put("name", name);
            n.put("displayName", name);
            n.put("shortName", pi.path("shortName").asText(name));
            n.put("displayShortName", pi.path("displayShortName").asText(name));
            n.put("valueType", "NUMBER");
            if (pi.has("expression")) {
                n.set("expression", pi.get("expression"));
            }
            final String progId = pi.path("program").path("id").asText("");
            if (!progId.isEmpty()) {
                n.put("programId", progId);
                n.set("program", pi.get("program"));
            }
            items.add(n);
        }

        // 4. Program Data Elements & Program Tracked Entity Attributes (Event data items)
        final Map<String, JsonNode> stageMap = loadStagePayloads();
        final Map<String, JsonNode> teaMap = loadTrackedEntityAttributes();
        for (final MirroredProgram p : mirror.findAllPrograms()) {
            final String progId = p.dhis2Uid();
            final String progName = p.displayName();
            // 4a. Stage Data Elements -> PROGRAM_DATA_ELEMENT
            final JsonNode stages = p.payload().get("programStages");
            if (stages != null && stages.isArray()) {
                final java.util.Set<String> seenDe = new java.util.HashSet<>();
                for (final JsonNode stageRef : stages) {
                    final String stageId = stageRef.path("id").asText("");
                    final JsonNode stage = stageMap.getOrDefault(stageId, stageRef);
                    final JsonNode psdes = stage.get("programStageDataElements");
                    if (psdes == null || !psdes.isArray()) {
                        continue;
                    }
                    for (final JsonNode psde : psdes) {
                        final JsonNode deNode = psde.get("dataElement");
                        if (deNode == null) {
                            continue;
                        }
                        final String deId = deNode.path("id").asText("");
                        if (deId.isEmpty() || !seenDe.add(deId)) {
                            continue;
                        }
                        final MirroredDataElement mirroredDe = deById.get(deId);
                        final String deName = mirroredDe != null
                                ? mirroredDe.displayName()
                                : deNode.path("displayName").asText(deNode.path("name").asText(deId));
                        final String valueType = mirroredDe != null && mirroredDe.valueType() != null
                                ? mirroredDe.valueType()
                                : deNode.path("valueType").asText("TEXT");
                        final String dimId = progId + "." + deId;
                        final String label = progName + " " + deName;
                        final ObjectNode n = MAPPER.createObjectNode();
                        n.put("id", dimId);
                        n.put("dimensionItem", dimId);
                        n.put("dimensionItemType", "PROGRAM_DATA_ELEMENT");
                        n.put("programId", progId);
                        n.put("name", label);
                        n.put("displayName", label);
                        n.put("shortName", deName);
                        n.put("displayShortName", deName);
                        n.put("valueType", valueType);
                        final String optSetId = mirroredDe != null
                                ? mirroredDe.payload().path("optionSet").path("id").asText("")
                                : deNode.path("optionSet").path("id").asText("");
                        if (!optSetId.isEmpty()) {
                            n.put("optionSetId", optSetId);
                        }
                        n.set("program", MAPPER.createObjectNode()
                                .put("id", progId).put("displayName", progName));
                        n.set("dataElement", MAPPER.createObjectNode()
                                .put("id", deId).put("name", deName)
                                .put("displayName", deName).put("valueType", valueType));
                        items.add(n);
                    }
                }
            }
            // 4b. Program Tracked Entity Attributes -> PROGRAM_ATTRIBUTE
            final JsonNode pteas = p.payload().get("programTrackedEntityAttributes");
            if (pteas != null && pteas.isArray()) {
                final java.util.Set<String> seenTea = new java.util.HashSet<>();
                for (final JsonNode ptea : pteas) {
                    final JsonNode teaRef = ptea.get("trackedEntityAttribute");
                    if (teaRef == null) {
                        continue;
                    }
                    final String teaId = teaRef.path("id").asText("");
                    if (teaId.isEmpty() || !seenTea.add(teaId)) {
                        continue;
                    }
                    final JsonNode teaFull = teaMap.getOrDefault(teaId, teaRef);
                    final String teaName = teaFull.path("displayName")
                            .asText(teaFull.path("name").asText(teaId));
                    final String valueType = teaFull.path("valueType").asText("TEXT");
                    final String dimId = progId + "." + teaId;
                    final String label = progName + " " + teaName;
                    final ObjectNode n = MAPPER.createObjectNode();
                    n.put("id", dimId);
                    n.put("dimensionItem", dimId);
                    n.put("dimensionItemType", "PROGRAM_ATTRIBUTE");
                    n.put("programId", progId);
                    n.put("name", label);
                    n.put("displayName", label);
                    n.put("shortName", teaName);
                    n.put("displayShortName", teaName);
                    n.put("valueType", valueType);
                    final String optSetId = teaFull.path("optionSet").path("id").asText("");
                    if (!optSetId.isEmpty()) {
                        n.put("optionSetId", optSetId);
                    }
                    n.set("program", MAPPER.createObjectNode()
                            .put("id", progId).put("displayName", progName));
                    items.add(n);
                }
            }
        }

        // 5. Data Set Reporting Rates
        for (final MirroredDataSet ds : mirror.findAllDataSets()) {
            for (final String[] metric : List.of(
                    new String[]{"REPORTING_RATE", "Reporting rate"},
                    new String[]{"REPORTING_RATE_ON_TIME", "Reporting rate on time"},
                    new String[]{"ACTUAL_REPORTS", "Actual reports"},
                    new String[]{"ACTUAL_REPORTS_ON_TIME", "Actual reports on time"},
                    new String[]{"EXPECTED_REPORTS", "Expected reports"})) {
                final ObjectNode n = MAPPER.createObjectNode();
                final String dimId = ds.dhis2Uid() + "." + metric[0];
                final String label = ds.displayName() + " - " + metric[1];
                n.put("id", dimId);
                n.put("dimensionItem", dimId);
                n.put("dimensionItemType", "REPORTING_RATE");
                n.put("name", label);
                n.put("displayName", label);
                n.put("shortName", label);
                n.put("displayShortName", label);
                n.put("valueType", "NUMBER");
                items.add(n);
            }
        }

        List<JsonNode> filtered = MetadataFilterEngine.filter(items, filters, rootJunction, query);
        filtered = MetadataFilterEngine.sort(filtered,
                (order == null || order.isEmpty()) ? List.of("displayName:iasc") : order);
        filtered = MetadataFilterEngine.applyFieldRenames(filtered, fields);
        return ResponseEntity.ok(MetadataFilterEngine.paginate(
                "dataItems", filtered, paging, page, pageSize));
    }

    // ---- /api/dataElementOperands (Data Visualizer, Maps, Aggregate Data Entry) ----

    @GetMapping("/dataElementOperands")
    public ResponseEntity<Map<String, Object>> dataElementOperands(
            final Authentication auth,
            @RequestParam(name = "fields", required = false) final String fields,
            @RequestParam(name = "filter", required = false) final List<String> filters,
            @RequestParam(name = "rootJunction", required = false) final String rootJunction,
            @RequestParam(name = "query", required = false) final String query,
            @RequestParam(name = "order", required = false) final List<String> order,
            @RequestParam(name = "paging", defaultValue = "true") final boolean paging,
            @RequestParam(name = "page", defaultValue = "1") final int page,
            @RequestParam(name = "pageSize", defaultValue = "50") final int pageSize) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, List<JsonNode>> cocsByCombo = loadCocsByCategoryCombo();
        final Map<String, List<String>> deGroupsByDe = loadGroupMemberships("dataElementGroups", "dataElements");
        final String defaultCocUid = resolveDefaultCocUid();
        final List<JsonNode> operands = new ArrayList<>();
        for (final MirroredDataElement de : mirror.findAllDataElements()) {
            if ("TRACKER".equalsIgnoreCase(de.domainType())) {
                continue;
            }
            final String ccId = de.payload().path("categoryCombo").path("id").asText("");
            final List<JsonNode> cocs = cocsByCombo.getOrDefault(ccId, List.of());
            final List<String> groupIds = deGroupsByDe.getOrDefault(de.dhis2Uid(), List.of());
            if (cocs.isEmpty()) {
                operands.add(buildOperand(de.dhis2Uid(), de.displayName(),
                        defaultCocUid, "default", "default", groupIds));
            } else {
                for (final JsonNode coc : cocs) {
                    final String cocId = coc.path("id").asText("");
                    final String cocName = coc.path("name").asText(coc.path("displayName").asText("default"));
                    final String cocDisplay = coc.path("displayName").asText(cocName);
                    operands.add(buildOperand(de.dhis2Uid(), de.displayName(),
                            cocId, cocName, cocDisplay, groupIds));
                }
            }
        }
        List<JsonNode> filtered = MetadataFilterEngine.filter(operands, filters, rootJunction, query);
        filtered = MetadataFilterEngine.sort(filtered,
                (order == null || order.isEmpty()) ? List.of("displayName:iasc") : order);
        filtered = MetadataFilterEngine.applyFieldRenames(filtered, fields);
        return ResponseEntity.ok(MetadataFilterEngine.paginate(
                "dataElementOperands", filtered, paging, page, pageSize));
    }

    // ---- /api/dimensions & /api/dimensions/{uid}/items (Data Visualizer sidebar) ----

    @GetMapping("/dimensions")
    public ResponseEntity<Map<String, Object>> dimensions(
            final Authentication auth,
            @RequestParam(name = "fields", required = false) final String fields,
            @RequestParam(name = "filter", required = false) final List<String> filters,
            @RequestParam(name = "rootJunction", required = false) final String rootJunction,
            @RequestParam(name = "query", required = false) final String query,
            @RequestParam(name = "order", required = false) final List<String> order,
            @RequestParam(name = "paging", defaultValue = "true") final boolean paging,
            @RequestParam(name = "page", defaultValue = "1") final int page,
            @RequestParam(name = "pageSize", defaultValue = "50") final int pageSize) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final List<JsonNode> dims = buildCustomDimensions();
        List<JsonNode> filtered = MetadataFilterEngine.filter(dims, filters, rootJunction, query);
        filtered = MetadataFilterEngine.sort(filtered,
                (order == null || order.isEmpty()) ? List.of("displayName:iasc") : order);
        filtered = MetadataFilterEngine.applyFieldRenames(filtered, fields);
        return ResponseEntity.ok(MetadataFilterEngine.paginate(
                "dimensions", filtered, paging, page, pageSize));
    }

    @GetMapping("/dimensions/{uid}/items")
    public ResponseEntity<Map<String, Object>> dimensionItems(
            final Authentication auth,
            @PathVariable("uid") final String uid,
            @RequestParam(name = "fields", required = false) final String fields,
            @RequestParam(name = "filter", required = false) final List<String> filters,
            @RequestParam(name = "rootJunction", required = false) final String rootJunction,
            @RequestParam(name = "query", required = false) final String query,
            @RequestParam(name = "order", required = false) final List<String> order,
            @RequestParam(name = "paging", defaultValue = "true") final boolean paging,
            @RequestParam(name = "page", defaultValue = "1") final int page,
            @RequestParam(name = "pageSize", defaultValue = "50") final int pageSize) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final List<JsonNode> items = loadDimensionItems(uid);
        List<JsonNode> filtered = MetadataFilterEngine.filter(items, filters, rootJunction, query);
        filtered = MetadataFilterEngine.sort(filtered,
                (order == null || order.isEmpty()) ? List.of("displayName:iasc") : order);
        filtered = MetadataFilterEngine.applyFieldRenames(filtered, fields);
        return ResponseEntity.ok(MetadataFilterEngine.paginate(
                "items", filtered, paging, page, pageSize));
    }

    // ---- /api/programDataElements (Data Visualizer, Maps, Line Listing) ----

    @GetMapping("/programDataElements")
    public ResponseEntity<Map<String, Object>> programDataElements(
            final Authentication auth,
            @RequestParam(name = "fields", required = false) final String fields,
            @RequestParam(name = "program", required = false) final String programUid,
            @RequestParam(name = "filter", required = false) final List<String> filters,
            @RequestParam(name = "rootJunction", required = false) final String rootJunction,
            @RequestParam(name = "query", required = false) final String query,
            @RequestParam(name = "order", required = false) final List<String> order,
            @RequestParam(name = "paging", defaultValue = "true") final boolean paging,
            @RequestParam(name = "page", defaultValue = "1") final int page,
            @RequestParam(name = "pageSize", defaultValue = "50") final int pageSize) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, MirroredDataElement> deMap = new LinkedHashMap<>();
        for (final MirroredDataElement de : mirror.findAllDataElements()) {
            deMap.put(de.dhis2Uid(), de);
        }
        final Map<String, JsonNode> stageMap = loadStagePayloads();
        final List<JsonNode> result = new ArrayList<>();
        final List<MirroredProgram> programs = (programUid != null && !programUid.isBlank())
                ? mirror.findProgram(programUid).map(List::of).orElse(List.of())
                : mirror.findAllPrograms();
        for (final MirroredProgram p : programs) {
            final JsonNode stages = p.payload().get("programStages");
            if (stages == null || !stages.isArray()) {
                continue;
            }
            final java.util.Set<String> seenDe = new java.util.HashSet<>();
            for (final JsonNode stageRef : stages) {
                final String stageId = stageRef.path("id").asText("");
                final JsonNode stage = stageMap.getOrDefault(stageId, stageRef);
                final JsonNode psdes = stage.get("programStageDataElements");
                if (psdes == null || !psdes.isArray()) {
                    continue;
                }
                for (final JsonNode psde : psdes) {
                    final JsonNode deNode = psde.get("dataElement");
                    if (deNode == null) {
                        continue;
                    }
                    final String deId = deNode.path("id").asText("");
                    if (deId.isEmpty() || !seenDe.add(deId)) {
                        continue;
                    }
                    final MirroredDataElement mirroredDe = deMap.get(deId);
                    final String deName = mirroredDe != null
                            ? mirroredDe.displayName()
                            : deNode.path("displayName").asText(deNode.path("name").asText(deId));
                    final String valueType = mirroredDe != null && mirroredDe.valueType() != null
                            ? mirroredDe.valueType()
                            : deNode.path("valueType").asText("TEXT");
                    final ObjectNode item = MAPPER.createObjectNode();
                    final String dimId = p.dhis2Uid() + "." + deId;
                    item.put("id", dimId);
                    item.put("dimensionItem", dimId);
                    item.put("dimensionItemType", "PROGRAM_DATA_ELEMENT");
                    item.put("name", deName);
                    item.put("displayName", deName);
                    item.put("shortName", deName);
                    item.put("displayShortName", deName);
                    item.put("valueType", valueType);
                    item.set("program", MAPPER.createObjectNode()
                            .put("id", p.dhis2Uid())
                            .put("displayName", p.displayName()));
                    final ObjectNode deObj = MAPPER.createObjectNode()
                            .put("id", deId)
                            .put("displayName", deName)
                            .put("valueType", valueType);
                    final JsonNode dePayload = mirroredDe != null ? mirroredDe.payload() : deNode;
                    final String aggType = dePayload.path("aggregationType").asText("SUM");
                    deObj.put("aggregationType", aggType);
                    item.put("aggregationType", aggType);
                    final JsonNode os = dePayload.get("optionSet");
                    if (os != null && os.isObject() && !os.path("id").asText("").isEmpty()) {
                        deObj.set("optionSet", os);
                        deObj.put("optionSetValue", true);
                        item.set("optionSet", os);
                        item.put("optionSetId", os.path("id").asText());
                        item.put("optionSetValue", true);
                    } else {
                        deObj.put("optionSetValue", false);
                        item.put("optionSetValue", false);
                    }
                    item.set("dataElement", deObj);
                    result.add(item);
                }
            }
        }
        List<JsonNode> filtered = MetadataFilterEngine.filter(result, filters, rootJunction, query);
        filtered = MetadataFilterEngine.sort(filtered,
                (order == null || order.isEmpty()) ? List.of("displayName:iasc") : order);
        filtered = MetadataFilterEngine.postProcess(filtered, fields);
        return ResponseEntity.ok(MetadataFilterEngine.paginate(
                "programDataElements", filtered, paging, page, pageSize));
    }

    // ---- /api/programs/orgUnits (Capture App program->orgUnits map) ----

    @GetMapping("/programs/orgUnits")
    public ResponseEntity<Map<String, List<String>>> programsOrgUnits(
            final Authentication auth,
            @RequestParam(name = "programs", required = false) final String programsCsv) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final java.util.Set<String> requested = new java.util.LinkedHashSet<>();
        if (programsCsv != null && !programsCsv.isBlank()) {
            for (final String p : programsCsv.split(",")) {
                final String t = p.trim();
                if (!t.isEmpty()) {
                    requested.add(t);
                }
            }
        }
        final EdgeOrgUnitBinding binding = bindingProvider == null || bindingProvider.getIfAvailable() == null
                ? null : bindingProvider.getIfAvailable().current();
        final List<String> fallbackOus = (binding != null && binding.isBound())
                ? List.of(binding.orgUnitId()) : List.of();
        final Map<String, List<String>> out = new LinkedHashMap<>();
        for (final MirroredProgram p : mirror.findAllPrograms()) {
            if (!requested.isEmpty() && !requested.contains(p.dhis2Uid())) {
                continue;
            }
            final List<String> ous = new ArrayList<>();
            final JsonNode arr = p.payload().get("organisationUnits");
            if (arr != null && arr.isArray()) {
                for (final JsonNode ou : arr) {
                    final String id = ou.path("id").asText("");
                    if (!id.isEmpty()) {
                        ous.add(id);
                    }
                }
            }
            out.put(p.dhis2Uid(), ous.isEmpty() ? fallbackOus : ous);
        }
        return ResponseEntity.ok(out);
    }

    // ---- /api/system/id (DHIS2 UID generator) ----

    @GetMapping("/system/id")
    public ResponseEntity<Map<String, Object>> generateIds(
            final Authentication auth,
            @RequestParam(name = "limit", defaultValue = "1") final int limit) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final int count = Math.max(1, Math.min(limit, 10000));
        final List<String> codes = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            codes.add(generateUid());
        }
        return ResponseEntity.ok(Map.of("codes", codes));
    }

    // ---- /api/icons (Capture, Maintenance, Maps, Data Visualizer) ----

    @GetMapping("/icons")
    public ResponseEntity<List<Map<String, Object>>> icons(final Authentication auth) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final List<Map<String, Object>> out = new ArrayList<>(BUILTIN_ICONS.size());
        for (final String key : BUILTIN_ICONS) {
            final Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", key);
            m.put("description", key.replace('_', ' '));
            m.put("keywords", List.of(key.split("_")));
            m.put("href", "/api/icons/" + key + "/icon.svg");
            out.add(m);
        }
        return ResponseEntity.ok(out);
    }

    @GetMapping(path = "/icons/{key}/icon.svg", produces = "image/svg+xml")
    public ResponseEntity<String> iconSvg(@PathVariable("key") final String key) {
        final String label = (key == null || key.isBlank()) ? "D"
                : key.substring(0, 1).toUpperCase(java.util.Locale.ROOT);
        final String svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 48 48\">"
                + "<rect width=\"48\" height=\"48\" rx=\"8\" fill=\"#2c6693\"/>"
                + "<text x=\"24\" y=\"31\" text-anchor=\"middle\" font-family=\"sans-serif\" "
                + "font-size=\"22\" font-weight=\"bold\" fill=\"#ffffff\">"
                + label + "</text></svg>";
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("image/svg+xml"))
                .body(svg);
    }

    // ---- /api/metadata (Import/Export App, Maintenance) ----

    @GetMapping("/metadata")
    public ResponseEntity<Map<String, Object>> exportMetadata(
            final Authentication auth,
            @RequestParam final Map<String, String> params) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, Object> out = new LinkedHashMap<>();
        out.put("system", Map.of(
                "id", "der-edge",
                "rev", "edge",
                "version", "2.44",
                "date", java.time.Instant.now().toString()));
        final boolean includeAll = params.isEmpty() || params.entrySet().stream()
                .noneMatch(e -> "true".equalsIgnoreCase(e.getValue()));
        if (includeAll || "true".equalsIgnoreCase(params.get("organisationUnits"))) {
            out.put("organisationUnits", mirror.findAllOrganisationUnits().stream()
                    .map(MirroredOrganisationUnit::payload).toList());
        }
        if (includeAll || "true".equalsIgnoreCase(params.get("dataElements"))) {
            out.put("dataElements", mirror.findAllDataElements().stream()
                    .map(MirroredDataElement::payload).toList());
        }
        if (includeAll || "true".equalsIgnoreCase(params.get("dataSets"))) {
            out.put("dataSets", mirror.findAllDataSets().stream()
                    .map(MirroredDataSet::payload).toList());
        }
        if (includeAll || "true".equalsIgnoreCase(params.get("programs"))) {
            out.put("programs", mirror.findAllPrograms().stream()
                    .map(MirroredProgram::payload).toList());
        }
        if (includeAll || "true".equalsIgnoreCase(params.get("trackedEntityTypes"))) {
            out.put("trackedEntityTypes", mirror.findAllTrackedEntityTypes().stream()
                    .map(ug.ac.mak.der.metadata.MirroredEntity::payload).toList());
        }
        for (final String res : List.of("indicators", "optionSets", "categoryCombos",
                "categories", "categoryOptions", "organisationUnitLevels",
                "organisationUnitGroups", "organisationUnitGroupSets",
                "validationRules", "legendSets", "relationshipTypes", "programIndicators")) {
            if ("true".equalsIgnoreCase(params.get(res))) {
                out.put(res, readCatalog(res));
            }
        }
        return ResponseEntity.ok(out);
    }

    private static final java.util.Set<String> ARTIFACT_RESOURCES = java.util.Set.of(
            "dashboards", "visualizations", "maps", "eventVisualizations",
            "eventCharts", "eventReports", "charts", "reports", "reportTables",
            "expressionDimensionItems", "externalMapLayers", "routes");

    @PostMapping(path = "/metadata", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> importMetadata(
            final Authentication auth,
            @RequestParam(name = "dryRun", defaultValue = "false") final boolean dryRun,
            @RequestParam(name = "async", defaultValue = "false") final boolean async,
            @RequestBody(required = false) final Map<String, Object> body) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        int created = 0;
        int updated = 0;
        int ignored = 0;
        final List<Map<String, Object>> typeReports = new ArrayList<>();
        if (body != null) {
            for (final Map.Entry<String, Object> entry : body.entrySet()) {
                if (!(entry.getValue() instanceof List<?> list)) {
                    continue;
                }
                final String resource = entry.getKey();
                final boolean isArtifact = ARTIFACT_RESOURCES.contains(resource);
                int resCreated = 0;
                int resUpdated = 0;
                int resIgnored = 0;
                for (final Object rawItem : list) {
                    if (!(rawItem instanceof Map<?, ?> itemMap)) {
                        resIgnored++;
                        continue;
                    }
                    final Map<String, Object> clean = new LinkedHashMap<>();
                    itemMap.forEach((k, v) -> clean.put(String.valueOf(k), v));
                    final String uid = clean.get("id") instanceof String s && !s.isBlank()
                            ? s : generateUid();
                    clean.put("id", uid);
                    final String name = clean.get("displayName") instanceof String dn && !dn.isBlank()
                            ? dn : clean.get("name") instanceof String n && !n.isBlank() ? n : uid;
                    clean.putIfAbsent("displayName", name);
                    clean.putIfAbsent("name", name);
                    if (dryRun) {
                        resCreated++;
                    } else {
                        try {
                            final String json = MAPPER.writeValueAsString(clean);
                            if (isArtifact) {
                                final Integer exists = jdbc.queryForObject(
                                        "SELECT count(*) FROM der.metadata_artifact "
                                                + "WHERE resource = ? AND uid = ?",
                                        Integer.class, resource, uid);
                                jdbc.update(
                                        "INSERT INTO der.metadata_artifact "
                                                + "(resource, uid, display_name, created_by, updated_by, payload) "
                                                + "VALUES (?, ?, ?, ?, ?, ?::jsonb) "
                                                + "ON CONFLICT (resource, uid) DO UPDATE SET "
                                                + "display_name = EXCLUDED.display_name, "
                                                + "updated_by = EXCLUDED.updated_by, "
                                                + "updated_at = now(), payload = EXCLUDED.payload",
                                        resource, uid, name, principal.userId(), principal.userId(), json);
                                if (exists != null && exists > 0) {
                                    resUpdated++;
                                } else {
                                    resCreated++;
                                }
                            } else {
                                final Integer exists = jdbc.queryForObject(
                                        "SELECT count(*) FROM der.metadata_catalog_item "
                                                + "WHERE resource = ? AND dhis2_uid = ?",
                                        Integer.class, resource, uid);
                                jdbc.update(
                                        "INSERT INTO der.metadata_catalog_item "
                                                + "(resource, dhis2_uid, display_name, payload) "
                                                + "VALUES (?, ?, ?, ?::jsonb) "
                                                + "ON CONFLICT (resource, dhis2_uid) DO UPDATE SET "
                                                + "display_name = EXCLUDED.display_name, "
                                                + "payload = EXCLUDED.payload",
                                        resource, uid, name, json);
                                if (exists != null && exists > 0) {
                                    resUpdated++;
                                } else {
                                    resCreated++;
                                }
                            }
                        } catch (final Exception ex) {
                            resIgnored++;
                        }
                    }
                }
                created += resCreated;
                updated += resUpdated;
                ignored += resIgnored;
                typeReports.add(Map.of(
                        "klass", resource,
                        "stats", Map.of(
                                "created", resCreated, "updated", resUpdated,
                                "deleted", 0, "ignored", resIgnored,
                                "total", resCreated + resUpdated + resIgnored)));
            }
        }
        final int total = created + updated + ignored;
        final Map<String, Object> stats = Map.of(
                "created", created, "updated", updated, "deleted", 0,
                "ignored", ignored, "total", total);
        final String jobId = generateUid();
        final Map<String, Object> importReport = Map.of(
                "responseType", "ImportReport",
                "status", "OK",
                "stats", stats,
                "typeReports", typeReports);
        SystemTasksController.recordTask(jdbc, principal, "METADATA_IMPORT", jobId,
                (dryRun ? "Validated " : "Imported ") + total + " metadata objects on edge", true);
        SystemTasksController.recordSummary(jdbc, principal, "METADATA_IMPORT", jobId, importReport);
        if (async) {
            return ResponseEntity.ok(Map.of(
                    "httpStatus", "OK",
                    "httpStatusCode", 200,
                    "status", "OK",
                    "message", "Initiated METADATA_IMPORT",
                    "response", Map.of(
                            "responseType", "JobConfiguration",
                            "id", jobId,
                            "name", "metadataImport",
                            "jobType", "METADATA_IMPORT",
                            "relativeNotifierEndpoint", "/api/system/tasks/METADATA_IMPORT/" + jobId)));
        }
        return ResponseEntity.ok(Map.of(
                "httpStatus", "OK",
                "httpStatusCode", 200,
                "status", "OK",
                "message", dryRun
                        ? "Metadata dry-run validated (" + total + " objects)."
                        : "Metadata imported on DER edge (" + created + " created, " + updated + " updated).",
                "response", importReport));
    }

    private String resolveDefaultCocUid() {
        try {
            final List<String> rows = jdbc.queryForList(
                    "SELECT dhis2_uid FROM der.metadata_category_option_combo "
                            + "WHERE lower(display_name) = 'default' LIMIT 1",
                    String.class);
            if (!rows.isEmpty() && rows.get(0) != null && !rows.get(0).isBlank()) {
                return rows.get(0);
            }
        } catch (final Exception ignored) {
            // fallback in unit tests
        }
        return "HllvX50cXC0";
    }

    // ---- helpers ----

    private ObjectNode buildOperand(final String deUid, final String deName,
                                    final String cocUid, final String cocName,
                                    final String cocDisplayName,
                                    final List<String> groupIds) {
        final ObjectNode op = MAPPER.createObjectNode();
        final String id = deUid + "." + cocUid;
        final String label = "default".equalsIgnoreCase(cocName)
                ? deName : deName + " " + cocDisplayName;
        op.put("id", id);
        op.put("dimensionItem", id);
        op.put("dimensionItemType", "DATA_ELEMENT_OPERAND");
        op.put("name", label);
        op.put("displayName", label);
        op.put("shortName", label);
        op.put("displayShortName", label);
        final ObjectNode deNode = MAPPER.createObjectNode()
                .put("id", deUid)
                .put("name", deName)
                .put("displayName", deName)
                .put("domainType", "AGGREGATE");
        attachGroupRefs(deNode, "dataElementGroups", groupIds);
        op.set("dataElement", deNode);
        op.set("categoryOptionCombo", MAPPER.createObjectNode()
                .put("id", cocUid)
                .put("name", cocName)
                .put("displayName", cocDisplayName));
        return op;
    }

    private static void attachGroupRefs(final ObjectNode target, final String fieldName,
                                        final List<String> groupIds) {
        if (groupIds == null || groupIds.isEmpty()) {
            return;
        }
        final com.fasterxml.jackson.databind.node.ArrayNode arr = MAPPER.createArrayNode();
        for (final String gid : groupIds) {
            arr.add(MAPPER.createObjectNode().put("id", gid));
        }
        target.set(fieldName, arr);
    }

    private Map<String, List<String>> loadGroupMemberships(final String groupResource,
                                                           final String memberField) {
        final Map<String, List<String>> reverse = new LinkedHashMap<>();
        for (final JsonNode group : readCatalog(groupResource)) {
            final String groupId = group.path("id").asText("");
            final JsonNode members = group.get(memberField);
            if (groupId.isEmpty() || members == null || !members.isArray()) {
                continue;
            }
            for (final JsonNode m : members) {
                final String memberId = m.path("id").asText("");
                if (!memberId.isEmpty()) {
                    reverse.computeIfAbsent(memberId, k -> new ArrayList<>()).add(groupId);
                }
            }
        }
        return reverse;
    }

    private Map<String, JsonNode> loadTrackedEntityAttributes() {
        final Map<String, JsonNode> map = new LinkedHashMap<>();
        try {
            final List<String> rows = jdbc.queryForList(
                    "SELECT payload::text FROM der.metadata_tracked_entity_attribute",
                    String.class);
            for (final String r : rows) {
                final JsonNode n = MAPPER.readTree(r);
                final String id = n.path("id").asText("");
                if (!id.isEmpty()) {
                    map.put(id, n);
                }
            }
        } catch (final Exception ignored) {
            // empty in mock tests
        }
        return map;
    }

    private List<JsonNode> buildCustomDimensions() {
        final List<JsonNode> out = new ArrayList<>();
        for (final JsonNode cat : readCatalog("categories")) {
            final String name = cat.path("displayName").asText(cat.path("name").asText(""));
            if ("default".equalsIgnoreCase(name)) {
                continue;
            }
            if (!cat.path("dataDimension").asBoolean(false)) {
                continue;
            }
            out.add(toDimensionNode(cat, "CATEGORY",
                    cat.path("dataDimensionType").asText("DISAGGREGATION")));
        }
        for (final JsonNode cogs : readCatalog("categoryOptionGroupSets")) {
            if (!cogs.path("dataDimension").asBoolean(true)) {
                continue;
            }
            out.add(toDimensionNode(cogs, "CATEGORY_OPTION_GROUP_SET",
                    cogs.path("dataDimensionType").asText("ATTRIBUTE")));
        }
        for (final JsonNode degs : readCatalog("dataElementGroupSets")) {
            if (!degs.path("dataDimension").asBoolean(true)) {
                continue;
            }
            out.add(toDimensionNode(degs, "DATA_ELEMENT_GROUP_SET", "DISAGGREGATION"));
        }
        for (final JsonNode ougs : readCatalog("organisationUnitGroupSets")) {
            if (!ougs.path("dataDimension").asBoolean(true)) {
                continue;
            }
            out.add(toDimensionNode(ougs, "ORGANISATION_UNIT_GROUP_SET", "DISAGGREGATION"));
        }
        return out;
    }

    private static ObjectNode toDimensionNode(final JsonNode src, final String dimType,
                                              final String dataDimType) {
        final ObjectNode n = MAPPER.createObjectNode();
        final String id = src.path("id").asText("");
        final String name = src.path("displayName").asText(src.path("name").asText(id));
        n.put("id", id);
        n.put("name", name);
        n.put("displayName", name);
        n.put("dimensionType", dimType);
        n.put("dataDimensionType", dataDimType);
        return n;
    }

    private List<JsonNode> loadDimensionItems(final String dimUid) {
        final Map<String, String[]> sources = Map.of(
                "categories", new String[]{"categoryOptions", "categoryOptions"},
                "categoryOptionGroupSets", new String[]{"categoryOptionGroups", "categoryOptionGroups"},
                "dataElementGroupSets", new String[]{"dataElementGroups", "dataElementGroups"},
                "organisationUnitGroupSets", new String[]{"organisationUnitGroups", "organisationUnitGroups"});
        for (final Map.Entry<String, String[]> entry : sources.entrySet()) {
            for (final JsonNode parent : readCatalog(entry.getKey())) {
                if (!dimUid.equals(parent.path("id").asText(""))) {
                    continue;
                }
                final JsonNode refs = parent.get(entry.getValue()[0]);
                if (refs == null || !refs.isArray()) {
                    return List.of();
                }
                final Map<String, JsonNode> catalogById = new LinkedHashMap<>();
                for (final JsonNode c : readCatalog(entry.getValue()[1])) {
                    catalogById.put(c.path("id").asText(""), c);
                }
                final List<JsonNode> out = new ArrayList<>();
                for (final JsonNode ref : refs) {
                    final String id = ref.path("id").asText("");
                    final JsonNode full = catalogById.getOrDefault(id, ref);
                    final String name = full.path("displayName")
                            .asText(full.path("name").asText(id));
                    final ObjectNode item = MAPPER.createObjectNode();
                    item.put("id", id);
                    item.put("dimensionItem", id);
                    item.put("name", name);
                    item.put("displayName", name);
                    out.add(item);
                }
                return out;
            }
        }
        return List.of();
    }

    private List<JsonNode> readCatalog(final String resource) {
        try {
            final List<String> rows = jdbc.queryForList(
                    "SELECT payload::text FROM der.metadata_catalog_item "
                            + "WHERE resource = ? ORDER BY display_name",
                    String.class, resource);
            final List<JsonNode> out = new ArrayList<>(rows.size());
            for (final String r : rows) {
                out.add(MAPPER.readTree(r));
            }
            return out;
        } catch (final Exception ex) {
            return List.of();
        }
    }

    private Map<String, List<JsonNode>> loadCocsByCategoryCombo() {
        final Map<String, List<JsonNode>> map = new LinkedHashMap<>();
        try {
            final List<String> rows = jdbc.queryForList(
                    "SELECT payload::text FROM der.metadata_category_option_combo ORDER BY display_name",
                    String.class);
            for (final String r : rows) {
                final JsonNode coc = MAPPER.readTree(r);
                final String ccId = coc.path("categoryCombo").path("id").asText("");
                if (!ccId.isEmpty()) {
                    map.computeIfAbsent(ccId, k -> new ArrayList<>()).add(coc);
                }
            }
        } catch (final Exception ignored) {
            // empty in mock tests
        }
        return map;
    }

    private Map<String, JsonNode> loadStagePayloads() {
        final Map<String, JsonNode> map = new LinkedHashMap<>();
        try {
            final List<String> rows = jdbc.queryForList(
                    "SELECT payload::text FROM der.metadata_program_stage", String.class);
            for (final String r : rows) {
                final JsonNode n = MAPPER.readTree(r);
                final String id = n.path("id").asText("");
                if (!id.isEmpty()) {
                    map.put(id, n);
                }
            }
        } catch (final Exception ignored) {
            // empty in mock tests
        }
        return map;
    }

    static String generateUid() {
        final char[] out = new char[11];
        out[0] = UID_ALPHABET[RNG.nextInt(52)];
        for (int i = 1; i < 11; i++) {
            out[i] = UID_ALPHABET[RNG.nextInt(UID_ALPHABET.length)];
        }
        return new String(out);
    }
}
