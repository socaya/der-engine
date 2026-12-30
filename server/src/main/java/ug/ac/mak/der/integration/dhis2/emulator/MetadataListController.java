package ug.ac.mak.der.integration.dhis2.emulator;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import org.springframework.beans.factory.ObjectProvider;

import ug.ac.mak.der.metadata.MetadataMirrorRepository;
import ug.ac.mak.der.metadata.MirroredEntity;
import ug.ac.mak.der.metadata.organisation.EdgeOrgUnitBinding;
import ug.ac.mak.der.metadata.organisation.OrgUnitBindingService;
import ug.ac.mak.der.security.EdgeUserPrincipal;

/**
 * DER's emulation of the DHIS2 Web API metadata list endpoints:
 *
 * <ul>
 *   <li>{@code GET /api/organisationUnits}</li>
 *   <li>{@code GET /api/dataElements}</li>
 *   <li>{@code GET /api/dataSets}</li>
 *   <li>{@code GET /api/programs}</li>
 *   <li>{@code GET /api/trackedEntityTypes}</li>
 *   <li>{@code GET /api/{resource}/{uid}} for each of the above</li>
 * </ul>
 *
 * <p>Each list response is DHIS2-shape-compatible: a top-level array keyed by
 * the resource name plus a {@code pager}. Fields are projected from the
 * mirrored JSONB payload so clients receive the full DHIS2 object. Phase 03b
 * does not implement field-filtering (DHIS2's {@code fields=} parameter) —
 * the stored payload is returned as-is.</p>
 */
@RestController
@RequestMapping(path = "/api", produces = MediaType.APPLICATION_JSON_VALUE)
public class MetadataListController {

    private final MetadataMirrorRepository mirror;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final ObjectProvider<OrgUnitBindingService> bindingProvider;

    public MetadataListController(final MetadataMirrorRepository mirror,
                                   final org.springframework.jdbc.core.JdbcTemplate jdbc,
                                   final ObjectProvider<OrgUnitBindingService> bindingProvider) {
        this.mirror = mirror;
        this.jdbc = jdbc;
        this.bindingProvider = bindingProvider;
    }

    @GetMapping("/organisationUnits")
    public ResponseEntity<Map<String, Object>> organisationUnits(
            final Authentication auth,
            @RequestParam(name = "fields", required = false) final String fields,
            @RequestParam(name = "pageSize", defaultValue = "50") final int pageSize,
            @RequestParam(name = "page", defaultValue = "1") final int page,
            @RequestParam(name = "paging", defaultValue = "true") final boolean paging,
            @RequestParam(name = "filter", required = false) final List<String> filters,
            @RequestParam(name = "rootJunction", required = false) final String rootJunction,
            @RequestParam(name = "query", required = false) final String query,
            @RequestParam(name = "order", required = false) final List<String> order,
            @RequestParam(name = "level", required = false) final Integer level,
            @RequestParam(name = "maxLevel", required = false) final Integer maxLevel,
            @RequestParam(name = "userOnly", defaultValue = "false") final boolean userOnly,
            @RequestParam(name = "userDataViewFallback", defaultValue = "false")
                final boolean userDataViewFallback,
            @RequestParam(name = "withinUserHierarchy", defaultValue = "false")
                final boolean withinUserHierarchy,
            @RequestParam(name = "withinUserSearchHierarchy", defaultValue = "false")
                final boolean withinUserSearchHierarchy) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final OrgUnitBindingService svc = bindingProvider.getIfAvailable();
        final EdgeOrgUnitBinding binding = svc == null ? null : svc.current();

        List<ug.ac.mak.der.metadata.MirroredOrganisationUnit> rows =
                mirror.findAllOrganisationUnits();

        final boolean noExplicitFilter = (filters == null || filters.isEmpty())
                && (query == null || query.isBlank());
        if ((noExplicitFilter || withinUserHierarchy || withinUserSearchHierarchy
                || userDataViewFallback)
                && binding != null && binding.isBound()) {
            rows = filterByBoundSubtree(rows, binding.orgUnitPath());
        }
        if (userOnly && binding != null && binding.isBound()) {
            rows = rows.stream()
                    .filter(ou -> binding.orgUnitId().equals(ou.dhis2Uid()))
                    .toList();
        }

        final Integer absoluteLevel = rewriteRequestedLevel(level, binding, rows);
        if (absoluteLevel != null) {
            rows = filterByLevel(rows, absoluteLevel);
        }
        if (maxLevel != null) {
            final Integer absMax = rewriteRequestedLevel(maxLevel, binding, rows);
            final int cap = absMax == null ? maxLevel : absMax;
            rows = rows.stream()
                    .filter(ou -> ou.level() == null || ou.level() <= cap)
                    .toList();
        }

        final Map<String, List<String>> ouGroups =
                loadCatalogGroupMemberships("organisationUnitGroups", "organisationUnits");
        final List<JsonNode> nodes = new ArrayList<>(rows.size());
        for (final var ou : rows) {
            nodes.add(enrichOrgUnit(ou, ouGroups.get(ou.dhis2Uid())));
        }
        // Apply generic MetadataFilterEngine for level:le/in/eq, id:in:[...],
        // organisationUnitGroups.id:eq/in, path:like:..., identifiable:token:...,
        // query=..., order=..., href sanitization, and fields ~rename(...)
        List<JsonNode> filtered = MetadataFilterEngine.filter(nodes, filters, rootJunction, query);
        filtered = MetadataFilterEngine.sort(filtered, order);
        filtered = MetadataFilterEngine.postProcess(filtered, fields);
        return ResponseEntity.ok(MetadataFilterEngine.paginate(
                "organisationUnits", filtered, paging, page, pageSize));
    }

    /** Ensure mirrored OU JSON carries level, path, parent, and reverse-joined
     *  organisationUnitGroups when present so generic filters work everywhere. */
    private static JsonNode enrichOrgUnit(final ug.ac.mak.der.metadata.MirroredOrganisationUnit ou) {
        return enrichOrgUnit(ou, null);
    }

    private static JsonNode enrichOrgUnit(final ug.ac.mak.der.metadata.MirroredOrganisationUnit ou,
                                          final List<String> groupIds) {
        final JsonNode raw = ou.payload();
        if (!(raw instanceof com.fasterxml.jackson.databind.node.ObjectNode)) {
            return raw;
        }
        final boolean needLevel = ou.level() != null && !raw.has("level");
        final boolean needPath = ou.path() != null && !raw.has("path");
        final boolean needParent = ou.parentUid() != null && !raw.has("parent");
        final boolean needGroups = groupIds != null && !groupIds.isEmpty()
                && (!raw.has("organisationUnitGroups") || raw.get("organisationUnitGroups").isEmpty());
        if (!needLevel && !needPath && !needParent && !needGroups) {
            return raw;
        }
        final com.fasterxml.jackson.databind.node.ObjectNode copy =
                (com.fasterxml.jackson.databind.node.ObjectNode) raw.deepCopy();
        if (needLevel) {
            copy.put("level", ou.level());
        }
        if (needPath) {
            copy.put("path", ou.path());
        }
        if (needParent) {
            copy.set("parent", SHARED_MAPPER.createObjectNode().put("id", ou.parentUid()));
        }
        if (needGroups) {
            final com.fasterxml.jackson.databind.node.ArrayNode arr = SHARED_MAPPER.createArrayNode();
            for (final String gid : groupIds) {
                arr.add(SHARED_MAPPER.createObjectNode().put("id", gid));
            }
            copy.set("organisationUnitGroups", arr);
        }
        return copy;
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper SHARED_MAPPER =
            new com.fasterxml.jackson.databind.ObjectMapper();

    /** FR-OU-003 — keep rows whose path falls under the bound OU's path
     *  (including the bound OU itself). Path format in the mirror is the
     *  DHIS2 convention: {@code /A/B/C} where each segment is an OU UID. */
    static List<ug.ac.mak.der.metadata.MirroredOrganisationUnit> filterByBoundSubtree(
            final List<ug.ac.mak.der.metadata.MirroredOrganisationUnit> rows,
            final String boundPath) {
        if (boundPath == null || boundPath.isBlank()) {
            return rows;
        }
        final List<ug.ac.mak.der.metadata.MirroredOrganisationUnit> out =
                new java.util.ArrayList<>(rows.size());
        for (final var ou : rows) {
            final String p = ou.path();
            if (p == null) {
                continue;
            }
            if (p.equals(boundPath) || p.startsWith(boundPath + "/")) {
                out.add(ou);
            }
        }
        return out;
    }

    static List<ug.ac.mak.der.metadata.MirroredOrganisationUnit> filterByLevel(
            final List<ug.ac.mak.der.metadata.MirroredOrganisationUnit> rows,
            final int level) {
        final List<ug.ac.mak.der.metadata.MirroredOrganisationUnit> out =
                new java.util.ArrayList<>(rows.size());
        for (final var ou : rows) {
            if (ou.level() != null && ou.level() == level) {
                out.add(ou);
            }
        }
        return out;
    }

    /** Resolve the bound OU's absolute level by looking it up in the
     *  filtered row set (we already restricted to the subtree so the
     *  bound OU row is in {@code rows}), then rewrite the app-supplied
     *  level offset onto the absolute hierarchy. Returns {@code null}
     *  when there's nothing to rewrite — caller should skip level
     *  filtering. */
    private static Integer rewriteRequestedLevel(
            final Integer requested,
            final EdgeOrgUnitBinding binding,
            final List<ug.ac.mak.der.metadata.MirroredOrganisationUnit> rows) {
        if (requested == null) {
            return null;
        }
        if (binding == null || !binding.isBound()) {
            return requested;
        }
        for (final var ou : rows) {
            if (binding.orgUnitId().equals(ou.dhis2Uid()) && ou.level() != null) {
                return ou.level() + requested - 1;
            }
        }
        return requested;
    }

    /**
     * Minimal DHIS2-web-api-style filter engine for the mirrored OU list.
     * Supports {@code field:op:value} tokens with AND semantics across
     * repeated {@code filter=} parameters. Recognised fields:
     * {@code level}, {@code displayName}, {@code parent.id},
     * {@code organisationUnitGroups.id}. Operators {@code eq}, {@code ilike}
     * (substring, case-insensitive). Unknown tokens are ignored silently so
     * clients get a response rather than a 400 for a typo.
     */
    static List<ug.ac.mak.der.metadata.MirroredOrganisationUnit> applyOrgUnitFilters(
            final List<ug.ac.mak.der.metadata.MirroredOrganisationUnit> rows,
            final List<String> filters) {
        if (filters == null || filters.isEmpty()) {
            return rows;
        }
        final List<ug.ac.mak.der.metadata.MirroredOrganisationUnit> out = new java.util.ArrayList<>(rows.size());
        for (final var ou : rows) {
            boolean keep = true;
            for (final String f : filters) {
                if (f == null || f.isBlank()) {
                    continue;
                }
                final String[] parts = f.split(":", 3);
                if (parts.length < 3) {
                    continue;
                }
                final String field = parts[0].trim();
                final String op = parts[1].trim();
                final String value = parts[2].trim();
                if (!matchOrgUnit(ou, field, op, value)) {
                    keep = false;
                    break;
                }
            }
            if (keep) {
                out.add(ou);
            }
        }
        return out;
    }

    private static boolean matchOrgUnit(final ug.ac.mak.der.metadata.MirroredOrganisationUnit ou,
                                         final String field, final String op, final String value) {
        if ("level".equals(field)) {
            final Integer lvl = ou.level();
            if (lvl == null) {
                return false;
            }
            if ("eq".equals(op)) {
                try {
                    return lvl.equals(Integer.valueOf(value));
                } catch (NumberFormatException ex) {
                    return false;
                }
            }
            return false;
        }
        if ("displayName".equals(field)) {
            final String name = ou.displayName();
            if (name == null) {
                return false;
            }
            if ("ilike".equals(op) || "like".equals(op)) {
                return name.toLowerCase().contains(value.toLowerCase());
            }
            if ("eq".equals(op)) {
                return name.equalsIgnoreCase(value);
            }
            return false;
        }
        if ("parent.id".equals(field)) {
            return "eq".equals(op) && value.equals(ou.parentUid());
        }
        if ("organisationUnitGroups.id".equals(field)) {
            if (!"eq".equals(op)) {
                return false;
            }
            final JsonNode p = ou.payload();
            if (p == null) {
                return false;
            }
            final JsonNode groups = p.get("organisationUnitGroups");
            if (groups == null || !groups.isArray()) {
                return false;
            }
            for (final JsonNode g : groups) {
                final JsonNode gid = g.get("id");
                if (gid != null && value.equals(gid.asText())) {
                    return true;
                }
            }
            return false;
        }
        return true;
    }

    /**
     * DHIS2 central's {@code /api/organisationUnits/{uid}} has two
     * shapes:
     * <ul>
     *   <li>default — single OU object (just the row).</li>
     *   <li>{@code ?includeDescendants=true} — wraps the OU + its
     *       descendants in {@code {organisationUnits: [...]}}.</li>
     * </ul>
     * eregisters' bulk metadata pull uses the descendants shape to
     * get the facility + any sub-clinics in one call. Returning the
     * bare object there would leave eregisters reading
     * {@code e.organisationUnits.organisationUnits} as undefined
     * and {@code putRows} throwing {@code Cannot read properties
     * of undefined (reading 'length')}.
     */
    @GetMapping("/organisationUnits/{uid}")
    public ResponseEntity<?> organisationUnit(final Authentication auth,
                                                  @PathVariable final String uid,
                                                  @RequestParam(name = "fields", required = false)
                                                      final String fields,
                                                  @RequestParam(name = "includeDescendants",
                                                          defaultValue = "false")
                                                      final boolean includeDescendants,
                                                  @RequestParam(name = "includeChildren",
                                                          defaultValue = "false")
                                                      final boolean includeChildren) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final var root = mirror.findOrganisationUnit(uid);
        if (root.isEmpty()) {
            return single(auth, "organisationUnit", uid, java.util.Optional.empty());
        }
        if (includeDescendants) {
            final String rootPath = root.get().path();
            final String descendantPrefix = rootPath == null ? null : rootPath + "/";
            final List<JsonNode> out = new ArrayList<>();
            out.add(hydrateOrgUnitChildren(root.get()));
            if (descendantPrefix != null) {
                for (final var ou : mirror.findAllOrganisationUnits()) {
                    if (ou.path() != null && ou.path().startsWith(descendantPrefix)) {
                        out.add(enrichOrgUnit(ou));
                    }
                }
            }
            return ResponseEntity.ok(Map.of("organisationUnits",
                    MetadataFilterEngine.postProcess(out, fields)));
        }
        if (includeChildren) {
            final List<JsonNode> out = new ArrayList<>();
            out.add(hydrateOrgUnitChildren(root.get()));
            for (final var ou : mirror.findAllOrganisationUnits()) {
                if (uid.equals(ou.parentUid())) {
                    out.add(enrichOrgUnit(ou));
                }
            }
            return ResponseEntity.ok(Map.of("organisationUnits",
                    MetadataFilterEngine.postProcess(out, fields)));
        }
        return ResponseEntity.ok(MetadataFilterEngine.postProcessSingle(
                hydrateOrgUnitChildren(root.get()), fields));
    }

    /** Populate {@code children} array and {@code leaf} flag on an OU so
     *  {@code @dhis2/ui}'s OrganisationUnitTree expands nodes cleanly. */
    private JsonNode hydrateOrgUnitChildren(final ug.ac.mak.der.metadata.MirroredOrganisationUnit root) {
        final JsonNode base = enrichOrgUnit(root);
        if (!(base instanceof com.fasterxml.jackson.databind.node.ObjectNode)) {
            return base;
        }
        if (base.has("children") && base.get("children").isArray() && !base.get("children").isEmpty()) {
            return base;
        }
        final List<ug.ac.mak.der.metadata.MirroredOrganisationUnit> all = mirror.findAllOrganisationUnits();
        if (all == null || all.isEmpty()) {
            return base;
        }
        final com.fasterxml.jackson.databind.node.ArrayNode children = SHARED_MAPPER.createArrayNode();
        for (final var candidate : all) {
            if (root.dhis2Uid().equals(candidate.parentUid())) {
                children.add(enrichOrgUnit(candidate));
            }
        }
        final com.fasterxml.jackson.databind.node.ObjectNode copy =
                (com.fasterxml.jackson.databind.node.ObjectNode) base.deepCopy();
        copy.set("children", children);
        copy.put("leaf", children.isEmpty());
        return copy;
    }

    @GetMapping("/dataElements")
    public ResponseEntity<Map<String, Object>> dataElements(
            final Authentication auth,
            @RequestParam(name = "fields", required = false) final String fields,
            @RequestParam(name = "pageSize", defaultValue = "50") final int pageSize,
            @RequestParam(name = "page", defaultValue = "1") final int page,
            @RequestParam(name = "paging", defaultValue = "true") final boolean paging,
            @RequestParam(name = "filter", required = false) final List<String> filters,
            @RequestParam(name = "rootJunction", required = false) final String rootJunction,
            @RequestParam(name = "query", required = false) final String query,
            @RequestParam(name = "order", required = false) final List<String> order) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, List<String>> groupMap =
                loadCatalogGroupMemberships("dataElementGroups", "dataElements");
        final Map<String, List<String>> dataSetMap = loadDataSetMembershipsByDataElement();
        final List<JsonNode> nodes = new ArrayList<>();
        for (final var de : mirror.findAllDataElements()) {
            final com.fasterxml.jackson.databind.node.ObjectNode copy =
                    (com.fasterxml.jackson.databind.node.ObjectNode) de.payload().deepCopy();
            if (!copy.has("dimensionItem")) {
                copy.put("dimensionItem", de.dhis2Uid());
            }
            if (!copy.has("dimensionItemType")) {
                copy.put("dimensionItemType", "DATA_ELEMENT");
            }
            if (!copy.has("domainType") && de.domainType() != null) {
                copy.put("domainType", de.domainType());
            }
            final List<String> gids = groupMap.get(de.dhis2Uid());
            if (gids != null && !gids.isEmpty()
                    && (!copy.has("dataElementGroups") || copy.get("dataElementGroups").isEmpty())) {
                final com.fasterxml.jackson.databind.node.ArrayNode arr = SHARED_MAPPER.createArrayNode();
                for (final String gid : gids) {
                    arr.add(SHARED_MAPPER.createObjectNode().put("id", gid));
                }
                copy.set("dataElementGroups", arr);
            }
            final List<String> dsIds = dataSetMap.get(de.dhis2Uid());
            if (dsIds != null && !dsIds.isEmpty()
                    && (!copy.has("dataSetElements") || copy.get("dataSetElements").isEmpty())) {
                final com.fasterxml.jackson.databind.node.ArrayNode dseArr = SHARED_MAPPER.createArrayNode();
                for (final String dsid : dsIds) {
                    dseArr.add(SHARED_MAPPER.createObjectNode().set("dataSet",
                            SHARED_MAPPER.createObjectNode().put("id", dsid)));
                }
                copy.set("dataSetElements", dseArr);
            }
            nodes.add(copy);
        }
        List<JsonNode> filtered = MetadataFilterEngine.filter(nodes, filters, rootJunction, query);
        filtered = MetadataFilterEngine.sort(filtered, order);
        filtered = MetadataFilterEngine.applyFieldRenames(filtered, fields);
        return ResponseEntity.ok(MetadataFilterEngine.paginate(
                "dataElements", filtered, paging, page, pageSize));
    }

    @GetMapping("/dataElements/{uid}")
    public ResponseEntity<?> dataElement(final Authentication auth, @PathVariable final String uid) {
        return single(auth, "dataElement", uid,
                mirror.findDataElement(uid).map(MirroredEntity::payload));
    }

    @GetMapping("/dataSets")
    public ResponseEntity<Map<String, Object>> dataSets(
            final Authentication auth,
            @RequestParam(name = "fields", required = false) final String fields,
            @RequestParam(name = "pageSize", defaultValue = "50") final int pageSize,
            @RequestParam(name = "page", defaultValue = "1") final int page,
            @RequestParam(name = "paging", defaultValue = "true") final boolean paging,
            @RequestParam(name = "orgUnit", required = false) final String orgUnit,
            @RequestParam(name = "filter", required = false) final List<String> filters,
            @RequestParam(name = "rootJunction", required = false) final String rootJunction,
            @RequestParam(name = "query", required = false) final String query,
            @RequestParam(name = "order", required = false) final List<String> order) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final List<ug.ac.mak.der.metadata.MirroredDataSet> all =
                mirror.findAllDataSets();
        final List<ug.ac.mak.der.metadata.MirroredDataSet> rows =
                orgUnit == null || orgUnit.isBlank()
                        ? all
                        : filterDataSetsByOrgUnit(all, orgUnit.trim());
        final Map<String, JsonNode> deById =
                loadPayloadMap("SELECT dhis2_uid, payload::text FROM der.metadata_data_element");
        final Map<String, JsonNode> ccById =
                loadPayloadMap("SELECT dhis2_uid, payload::text FROM der.metadata_catalog_item "
                        + "WHERE resource = 'categoryCombos'");
        final List<JsonNode> nodes = new ArrayList<>(rows.size());
        for (final var ds : rows) {
            final com.fasterxml.jackson.databind.node.ObjectNode copy =
                    hydrateDataSet(ds.payload(), deById, ccById);
            if (!copy.has("dimensionItem")) {
                copy.put("dimensionItem", ds.dhis2Uid());
            }
            if (!copy.has("dimensionItemType")) {
                copy.put("dimensionItemType", "REPORTING_RATE");
            }
            nodes.add(copy);
        }
        List<JsonNode> filtered = MetadataFilterEngine.filter(nodes, filters, rootJunction, query);
        filtered = MetadataFilterEngine.sort(filtered, order);
        filtered = MetadataFilterEngine.applyFieldRenames(filtered, fields);
        return ResponseEntity.ok(MetadataFilterEngine.paginate(
                "dataSets", filtered, paging, page, pageSize));
    }

    static List<ug.ac.mak.der.metadata.MirroredDataSet> filterDataSetsByOrgUnit(
            final List<ug.ac.mak.der.metadata.MirroredDataSet> rows,
            final String orgUnitUid) {
        final List<ug.ac.mak.der.metadata.MirroredDataSet> kept =
                new java.util.ArrayList<>(rows.size());
        for (final var ds : rows) {
            final JsonNode ous = ds.payload().get("organisationUnits");
            if (ous == null || !ous.isArray()) {
                continue;
            }
            for (final JsonNode node : ous) {
                final JsonNode id = node.get("id");
                if (id != null && orgUnitUid.equals(id.asText())) {
                    kept.add(ds);
                    break;
                }
            }
        }
        return kept;
    }

    @GetMapping("/dataSets/{uid}")
    public ResponseEntity<?> dataSet(final Authentication auth,
                                     @PathVariable final String uid,
                                     @RequestParam(name = "fields", required = false) final String fields) {
        final var opt = mirror.findDataSet(uid);
        if (opt.isEmpty()) {
            return single(auth, "dataSet", uid, java.util.Optional.empty());
        }
        final Map<String, JsonNode> deById =
                loadPayloadMap("SELECT dhis2_uid, payload::text FROM der.metadata_data_element");
        final Map<String, JsonNode> ccById =
                loadPayloadMap("SELECT dhis2_uid, payload::text FROM der.metadata_catalog_item "
                        + "WHERE resource = 'categoryCombos'");
        final JsonNode hydrated = hydrateDataSet(opt.get().payload(), deById, ccById);
        return single(auth, "dataSet", uid,
                java.util.Optional.of(MetadataFilterEngine.postProcessSingle(hydrated, fields)));
    }

    /** Hydrate shallow {@code dataSetElements[].dataElement} and {@code categoryCombo}
     *  references on a DataSet so Aggregate Data Entry, Reports, and Data Quality
     *  receive full dataElement metadata (valueType, displayFormName, categoryCombo, optionSet). */
    private static com.fasterxml.jackson.databind.node.ObjectNode hydrateDataSet(
            final JsonNode raw,
            final Map<String, JsonNode> deById,
            final Map<String, JsonNode> ccById) {
        final com.fasterxml.jackson.databind.node.ObjectNode copy =
                (com.fasterxml.jackson.databind.node.ObjectNode) raw.deepCopy();
        final JsonNode cc = copy.get("categoryCombo");
        if (cc != null && cc.isObject() && cc.hasNonNull("id") && !cc.has("categoryOptionCombos")) {
            final JsonNode fullCc = ccById.get(cc.path("id").asText(""));
            if (fullCc != null && fullCc.isObject()) {
                copy.set("categoryCombo", fullCc.deepCopy());
            }
        }
        final JsonNode dses = copy.get("dataSetElements");
        if (dses instanceof com.fasterxml.jackson.databind.node.ArrayNode && !deById.isEmpty()) {
            final com.fasterxml.jackson.databind.node.ArrayNode hydratedDses =
                    SHARED_MAPPER.createArrayNode();
            for (final JsonNode dse : dses) {
                if (dse.isObject() && dse.has("dataElement")) {
                    final JsonNode deRef = dse.get("dataElement");
                    final String deId = deRef.path("id").asText("");
                    final JsonNode fullDe = !deId.isEmpty() ? deById.get(deId) : null;
                    if (fullDe != null && fullDe.isObject() && !deRef.has("valueType")) {
                        final com.fasterxml.jackson.databind.node.ObjectNode dseCopy =
                                (com.fasterxml.jackson.databind.node.ObjectNode) dse.deepCopy();
                        final com.fasterxml.jackson.databind.node.ObjectNode deCopy =
                                (com.fasterxml.jackson.databind.node.ObjectNode) fullDe.deepCopy();
                        final JsonNode deCc = deCopy.get("categoryCombo");
                        if (deCc != null && deCc.isObject() && deCc.hasNonNull("id")
                                && !deCc.has("categoryOptionCombos")) {
                            final JsonNode fullDeCc = ccById.get(deCc.path("id").asText(""));
                            if (fullDeCc != null && fullDeCc.isObject()) {
                                deCopy.set("categoryCombo", fullDeCc.deepCopy());
                            }
                        }
                        dseCopy.set("dataElement", deCopy);
                        hydratedDses.add(dseCopy);
                        continue;
                    }
                }
                hydratedDses.add(dse);
            }
            copy.set("dataSetElements", hydratedDses);
        }
        return copy;
    }

    @GetMapping("/programs")
    public ResponseEntity<Map<String, Object>> programs(
            final Authentication auth,
            @RequestParam(name = "fields", required = false) final String fields,
            @RequestParam(name = "pageSize", defaultValue = "50") final int pageSize,
            @RequestParam(name = "page", defaultValue = "1") final int page,
            @RequestParam(name = "paging", defaultValue = "true") final boolean paging,
            @RequestParam(name = "filter", required = false) final List<String> filters,
            @RequestParam(name = "rootJunction", required = false) final String rootJunction,
            @RequestParam(name = "query", required = false) final String query,
            @RequestParam(name = "order", required = false) final List<String> order) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final List<JsonNode> nodes = new ArrayList<>();
        final java.util.Set<String> seenIds = new java.util.HashSet<>();
        final ProgramHydrationCache hydration = loadProgramHydrationCache();
        for (final var p : mirror.findAllPrograms()) {
            final String pid = p.dhis2Uid();
            final String pname = p.displayName();
            if (pid == null || pid.isBlank() || !seenIds.add(pid)) {
                continue;
            }
            final JsonNode raw = p.payload();
            if (raw == null || !raw.isObject()) {
                continue;
            }
            // Skip incomplete stub fixtures that carry only {"id": "..."} with no
            // programType or name — DHIS2 Capture's metadata loader crashes on
            // missing programStages / programTrackedEntityAttributes / programType.
            final String effectiveName = raw.path("displayName")
                    .asText(raw.path("name").asText(""));
            final String programType = raw.path("programType").asText("");
            if (programType.isBlank() && effectiveName.isBlank()) {
                continue;
            }
            final JsonNode hydrated = hydrateProgramFull(raw, pname, hydration);
            nodes.add(hydrated);
        }
        List<JsonNode> filtered = MetadataFilterEngine.filter(nodes, filters, rootJunction, query);
        filtered = MetadataFilterEngine.sort(filtered, order);
        filtered = MetadataFilterEngine.postProcess(filtered, fields);
        return ResponseEntity.ok(MetadataFilterEngine.paginate(
                "programs", filtered, paging, page, pageSize));
    }

    /**
     * DHIS2 custom apps (eregisters' metadata sync, Capture) read
     * {@code programs/{uid}} with deep projections covering
     * {@code programStages}, {@code programSections}, {@code categoryCombo},
     * {@code programTrackedEntityAttributes[trackedEntityAttribute[optionSet]]},
     * and {@code programStageDataElements[dataElement[optionSet]]}.
     * Hydrate all shallow {@code {id}} references from the local mirror so
     * stock DHIS2 apps never hit {@code undefined.map(...)}.
     */
    @GetMapping("/programs/{uid}")
    public ResponseEntity<?> program(final Authentication auth, @PathVariable final String uid) {
        final var p = mirror.findProgram(uid);
        if (p.isEmpty()) {
            return single(auth, "program", uid, java.util.Optional.empty());
        }
        final ProgramHydrationCache hydration = loadProgramHydrationCache();
        final JsonNode hydrated = hydrateProgramFull(p.get().payload(), p.get().displayName(), hydration);
        return single(auth, "program", uid, java.util.Optional.of(hydrated));
    }

    private record ProgramHydrationCache(
            Map<String, JsonNode> stages,
            Map<String, JsonNode> programSections,
            Map<String, JsonNode> categoryCombos,
            Map<String, JsonNode> teas,
            Map<String, JsonNode> dataElements,
            Map<String, JsonNode> optionSets) { }

    private ProgramHydrationCache loadProgramHydrationCache() {
        return new ProgramHydrationCache(
                loadPayloadMap("SELECT dhis2_uid, payload::text FROM der.metadata_program_stage"),
                loadPayloadMap("SELECT dhis2_uid, payload::text FROM der.metadata_catalog_item "
                        + "WHERE resource = 'programSections'"),
                loadPayloadMap("SELECT dhis2_uid, payload::text FROM der.metadata_catalog_item "
                        + "WHERE resource = 'categoryCombos'"),
                loadPayloadMap("SELECT dhis2_uid, payload::text FROM der.metadata_tracked_entity_attribute"),
                loadPayloadMap("SELECT dhis2_uid, payload::text FROM der.metadata_data_element"),
                loadPayloadMap("SELECT dhis2_uid, payload::text FROM der.metadata_catalog_item "
                        + "WHERE resource = 'optionSets'"));
    }

    private Map<String, JsonNode> loadPayloadMap(final String sql) {
        final Map<String, JsonNode> out = new java.util.HashMap<>();
        try {
            jdbc.query(sql, (rs) -> {
                final String uid = rs.getString(1);
                final String text = rs.getString(2);
                if (uid != null && text != null) {
                    try {
                        out.put(uid, SHARED_MAPPER.readTree(text));
                    } catch (final java.io.IOException ignored) { }
                }
            });
        } catch (final org.springframework.dao.DataAccessException | NullPointerException ignored) {
            // Mocked JdbcTemplate in lightweight unit tests — fall back gracefully.
        }
        return out;
    }

    private JsonNode hydrateProgramFull(final JsonNode program,
                                        final String fallbackName,
                                        final ProgramHydrationCache cache) {
        if (program == null || !program.isObject()) {
            return program;
        }
        final com.fasterxml.jackson.databind.node.ObjectNode out =
                (com.fasterxml.jackson.databind.node.ObjectNode) program.deepCopy();

        // Ensure essential top-level fields exist (prevents Capture convert$7 crashes).
        if (!out.hasNonNull("displayName") && !out.hasNonNull("name")
                && fallbackName != null && !fallbackName.isBlank()) {
            out.put("displayName", fallbackName);
            out.put("name", fallbackName);
        }

        // 1. Hydrate programStages (batch map first, single-row JDBC fallback for mocked unit tests).
        final JsonNode stages = out.get("programStages");
        if (stages instanceof com.fasterxml.jackson.databind.node.ArrayNode && stages.size() > 0) {
            final com.fasterxml.jackson.databind.node.ArrayNode hydratedStages =
                    SHARED_MAPPER.createArrayNode();
            for (final JsonNode ref : stages) {
                final String stageId = ref.path("id").asText("");
                JsonNode stageNode = !stageId.isEmpty() ? cache.stages().get(stageId) : null;
                if (stageNode == null && !stageId.isEmpty()) {
                    try {
                        final String payload = jdbc.queryForObject(
                                "SELECT payload::text FROM der.metadata_program_stage WHERE dhis2_uid = ?",
                                String.class, stageId);
                        if (payload != null) {
                            stageNode = SHARED_MAPPER.readTree(payload);
                        }
                    } catch (final org.springframework.dao.DataAccessException
                            | java.io.IOException ignored) { }
                }
                hydratedStages.add(hydrateStageDataElements(stageNode != null ? stageNode : ref, cache));
            }
            out.set("programStages", hydratedStages);
        } else if (!out.has("programStages") || !out.get("programStages").isArray()) {
            out.set("programStages", SHARED_MAPPER.createArrayNode());
        }

        // 2. Hydrate programSections (Capture convert$7 calls section.trackedEntityAttributes.map(...)).
        final JsonNode sections = out.get("programSections");
        if (sections instanceof com.fasterxml.jackson.databind.node.ArrayNode && sections.size() > 0) {
            final com.fasterxml.jackson.databind.node.ArrayNode hydratedSections =
                    SHARED_MAPPER.createArrayNode();
            for (final JsonNode ref : sections) {
                final String secId = ref.path("id").asText("");
                final JsonNode full = !secId.isEmpty() ? cache.programSections().get(secId) : null;
                final com.fasterxml.jackson.databind.node.ObjectNode secObj =
                        full != null && full.isObject()
                                ? (com.fasterxml.jackson.databind.node.ObjectNode) full.deepCopy()
                                : (ref.isObject()
                                        ? (com.fasterxml.jackson.databind.node.ObjectNode) ref.deepCopy()
                                        : SHARED_MAPPER.createObjectNode());
                if (!secObj.has("trackedEntityAttributes")
                        || !secObj.get("trackedEntityAttributes").isArray()) {
                    secObj.set("trackedEntityAttributes", SHARED_MAPPER.createArrayNode());
                }
                hydratedSections.add(secObj);
            }
            out.set("programSections", hydratedSections);
        } else if (!out.has("programSections") || !out.get("programSections").isArray()) {
            out.set("programSections", SHARED_MAPPER.createArrayNode());
        }

        // 3. Hydrate categoryCombo & enrollmentCategoryCombo (Capture requires isDefault, displayName, categories).
        final JsonNode cc = out.get("categoryCombo");
        if (cc != null && cc.isObject() && cc.hasNonNull("id") && !cc.has("categories")) {
            final JsonNode fullCc = cache.categoryCombos().get(cc.path("id").asText(""));
            if (fullCc != null && fullCc.isObject()) {
                out.set("categoryCombo", fullCc.deepCopy());
            }
        }
        final JsonNode ecc = out.get("enrollmentCategoryCombo");
        if (ecc != null && ecc.isObject() && ecc.hasNonNull("id") && !ecc.has("categories")) {
            final JsonNode fullEcc = cache.categoryCombos().get(ecc.path("id").asText(""));
            if (fullEcc != null && fullEcc.isObject()) {
                out.set("enrollmentCategoryCombo", fullEcc.deepCopy());
            }
        }

        // 4. Hydrate programTrackedEntityAttributes[].trackedEntityAttribute (with optionSet version).
        final JsonNode pteas = out.get("programTrackedEntityAttributes");
        if (pteas instanceof com.fasterxml.jackson.databind.node.ArrayNode) {
            final com.fasterxml.jackson.databind.node.ArrayNode hydratedPteas =
                    SHARED_MAPPER.createArrayNode();
            for (final JsonNode ptea : pteas) {
                if (ptea.isObject() && ptea.has("trackedEntityAttribute")) {
                    final String teaId = ptea.path("trackedEntityAttribute").path("id").asText("");
                    final JsonNode fullTea = !teaId.isEmpty() ? cache.teas().get(teaId) : null;
                    if (fullTea != null && fullTea.isObject()) {
                        final com.fasterxml.jackson.databind.node.ObjectNode pteaCopy =
                                (com.fasterxml.jackson.databind.node.ObjectNode) ptea.deepCopy();
                        pteaCopy.set("trackedEntityAttribute", hydrateOptionSetRef(fullTea, cache));
                        hydratedPteas.add(pteaCopy);
                        continue;
                    }
                }
                hydratedPteas.add(ptea);
            }
            out.set("programTrackedEntityAttributes", hydratedPteas);
        } else {
            out.set("programTrackedEntityAttributes", SHARED_MAPPER.createArrayNode());
        }

        return out;
    }

    private static JsonNode hydrateStageDataElements(final JsonNode stage,
                                                     final ProgramHydrationCache cache) {
        if (stage == null || !stage.isObject()) {
            return stage;
        }
        final com.fasterxml.jackson.databind.node.ObjectNode copy =
                (com.fasterxml.jackson.databind.node.ObjectNode) stage.deepCopy();
        if (!copy.has("programStageDataElements") || !copy.get("programStageDataElements").isArray()) {
            copy.set("programStageDataElements", SHARED_MAPPER.createArrayNode());
        }
        if (!copy.has("programStageSections") || !copy.get("programStageSections").isArray()) {
            copy.set("programStageSections", SHARED_MAPPER.createArrayNode());
        }
        if (!copy.has("translations") || !copy.get("translations").isArray()) {
            copy.set("translations", SHARED_MAPPER.createArrayNode());
        }
        final JsonNode psdes = copy.get("programStageDataElements");
        if (!(psdes instanceof com.fasterxml.jackson.databind.node.ArrayNode) || psdes.isEmpty()) {
            return copy;
        }
        final com.fasterxml.jackson.databind.node.ArrayNode hydratedPsdes =
                SHARED_MAPPER.createArrayNode();
        for (final JsonNode psde : psdes) {
            if (psde.isObject() && psde.has("dataElement")) {
                final String deId = psde.path("dataElement").path("id").asText("");
                final JsonNode fullDe = !deId.isEmpty() ? cache.dataElements().get(deId) : null;
                if (fullDe != null && fullDe.isObject()) {
                    final com.fasterxml.jackson.databind.node.ObjectNode psdeCopy =
                            (com.fasterxml.jackson.databind.node.ObjectNode) psde.deepCopy();
                    psdeCopy.set("dataElement", hydrateOptionSetRef(fullDe, cache));
                    hydratedPsdes.add(psdeCopy);
                    continue;
                }
            }
            hydratedPsdes.add(psde);
        }
        copy.set("programStageDataElements", hydratedPsdes);
        return copy;
    }

    private static JsonNode hydrateOptionSetRef(final JsonNode entity,
                                                final ProgramHydrationCache cache) {
        final JsonNode os = entity.get("optionSet");
        if (os == null || !os.isObject() || !os.hasNonNull("id") || os.hasNonNull("version")) {
            return entity;
        }
        final JsonNode fullOs = cache.optionSets().get(os.path("id").asText(""));
        if (fullOs == null || !fullOs.isObject()) {
            return entity;
        }
        final com.fasterxml.jackson.databind.node.ObjectNode copy =
                (com.fasterxml.jackson.databind.node.ObjectNode) entity.deepCopy();
        final com.fasterxml.jackson.databind.node.ObjectNode osCopy =
                SHARED_MAPPER.createObjectNode();
        osCopy.put("id", fullOs.path("id").asText(os.path("id").asText()));
        osCopy.put("version", fullOs.path("version").asInt(1));
        if (fullOs.hasNonNull("displayName")) {
            osCopy.put("displayName", fullOs.path("displayName").asText());
        }
        copy.set("optionSet", osCopy);
        return copy;
    }

    @GetMapping("/trackedEntityTypes")
    public ResponseEntity<Map<String, Object>> trackedEntityTypes(
            final Authentication auth,
            @RequestParam(name = "fields", required = false) final String fields,
            @RequestParam(name = "pageSize", defaultValue = "50") final int pageSize,
            @RequestParam(name = "page", defaultValue = "1") final int page,
            @RequestParam(name = "paging", defaultValue = "true") final boolean paging,
            @RequestParam(name = "filter", required = false) final List<String> filters,
            @RequestParam(name = "rootJunction", required = false) final String rootJunction,
            @RequestParam(name = "query", required = false) final String query,
            @RequestParam(name = "order", required = false) final List<String> order) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, JsonNode> teas = loadPayloadMap(
                "SELECT dhis2_uid, payload::text FROM der.metadata_tracked_entity_attribute");
        final List<JsonNode> hydrated = new ArrayList<>();
        for (final var tet : mirror.findAllTrackedEntityTypes()) {
            hydrated.add(hydrateTrackedEntityType(tet.payload(), teas));
        }
        List<JsonNode> filtered = MetadataFilterEngine.filter(hydrated, filters, rootJunction, query);
        filtered = MetadataFilterEngine.sort(filtered, order);
        filtered = MetadataFilterEngine.postProcess(filtered, fields);
        return ResponseEntity.ok(MetadataFilterEngine.paginate(
                "trackedEntityTypes", filtered, paging, page, pageSize));
    }

    @GetMapping("/trackedEntityTypes/{uid}")
    public ResponseEntity<?> trackedEntityType(
            final Authentication auth,
            @PathVariable final String uid,
            @RequestParam(name = "fields", required = false) final String fields) {
        final Map<String, JsonNode> teas = loadPayloadMap(
                "SELECT dhis2_uid, payload::text FROM der.metadata_tracked_entity_attribute");
        return single(auth, "trackedEntityType", uid,
                mirror.findTrackedEntityType(uid)
                        .map(t -> MetadataFilterEngine.postProcessSingle(
                                hydrateTrackedEntityType(t.payload(), teas), fields)));
    }

    private JsonNode hydrateTrackedEntityType(final JsonNode raw, final Map<String, JsonNode> teas) {
        if (raw == null || !raw.isObject()) {
            return raw;
        }
        final JsonNode tetas = raw.get("trackedEntityTypeAttributes");
        if (tetas == null || !tetas.isArray() || teas.isEmpty()) {
            return raw;
        }
        final com.fasterxml.jackson.databind.node.ObjectNode copy =
                (com.fasterxml.jackson.databind.node.ObjectNode) raw.deepCopy();
        final com.fasterxml.jackson.databind.node.ArrayNode newTetas = SHARED_MAPPER.createArrayNode();
        for (final JsonNode item : tetas) {
            if (item != null && item.isObject()) {
                final com.fasterxml.jackson.databind.node.ObjectNode itemCopy =
                        (com.fasterxml.jackson.databind.node.ObjectNode) item.deepCopy();
                final String teaId = itemCopy.path("trackedEntityAttribute").path("id").asText("");
                if (!teaId.isEmpty() && teas.containsKey(teaId)) {
                    itemCopy.set("trackedEntityAttribute", teas.get(teaId));
                }
                newTetas.add(itemCopy);
            }
        }
        copy.set("trackedEntityTypeAttributes", newTetas);
        return copy;
    }

    /**
     * DHIS2-shaped {@code /api/<resource>/{uid}} responder.
     *
     * <p>When the mirror doesn't carry the row, return the exact
     * error envelope DHIS2 central emits:
     * {@code {httpStatus, httpStatusCode, status, message}} with
     * a human-readable message that names the resource + uid.
     * Stock DHIS2 apps (eregisters, Capture) surface the
     * {@code message} field to the operator; a bare 404 with no
     * body degrades to "An unknown error occurred (404)" which
     * sends operators on a wild goose chase. Pointing the message
     * at "{resource} with id {uid} does not exist on this edge
     * — run metadata sync to pull it from central" tells the
     * operator exactly what to do.</p>
     */
    private static ResponseEntity<?> single(final Authentication auth,
                                                final String resource,
                                                final String uid,
                                                final java.util.Optional<JsonNode> payload) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        if (payload.isPresent()) {
            return ResponseEntity.ok(MetadataFilterEngine.postProcessSingle(payload.get(), null));
        }
        return ResponseEntity.status(org.springframework.http.HttpStatus.NOT_FOUND)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of(
                        "httpStatus", "NotFound",
                        "httpStatusCode", 404,
                        "status", "ERROR",
                        "message", resource + " with id " + uid
                                + " does not exist on this edge."
                                + " Run metadata sync to pull it from central"
                                + " (Admin → Sync → Metadata).",
                        "resource", resource,
                        "uid", uid));
    }

    private static Map<String, Object> buildList(final String key,
                                                  final List<? extends MirroredEntity> rows,
                                                  final int page,
                                                  final int pageSize) {
        final int safeSize = Math.max(1, Math.min(pageSize, 500));
        final int safePage = Math.max(1, page);
        final int total = rows.size();
        final int from = Math.min((safePage - 1) * safeSize, total);
        final int to = Math.min(from + safeSize, total);
        final List<JsonNode> payloads = new ArrayList<>(to - from);
        for (int i = from; i < to; i++) {
            payloads.add(rows.get(i).payload());
        }
        final Map<String, Object> pager = new LinkedHashMap<>();
        pager.put("page", safePage);
        pager.put("pageSize", safeSize);
        pager.put("total", total);
        pager.put("pageCount", (int) Math.ceil(total / (double) safeSize));
        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("pager", pager);
        body.put(key, payloads);
        return body;
    }

    private static Map<String, Object> buildFilteredList(
            final String key,
            final List<? extends MirroredEntity> rows,
            final List<String> filters,
            final String rootJunction,
            final String query,
            final List<String> order,
            final boolean paging,
            final int page,
            final int pageSize) {
        final List<JsonNode> nodes = new ArrayList<>(rows.size());
        for (final MirroredEntity e : rows) {
            nodes.add(e.payload());
        }
        List<JsonNode> filtered = MetadataFilterEngine.filter(nodes, filters, rootJunction, query);
        filtered = MetadataFilterEngine.sort(filtered, order);
        filtered = MetadataFilterEngine.postProcess(filtered, null);
        return MetadataFilterEngine.paginate(key, filtered, paging, page, pageSize);
    }

    // ─── Dedicated-table resources served through the catalog shape ──

    @GetMapping({
            "/programRules", "/programRuleActions",
            "/trackedEntityAttributes", "/programStages",
            "/categoryOptionCombos"
    })
    public ResponseEntity<Map<String, Object>> dedicatedList(
            final Authentication auth,
            final HttpServletRequest request,
            @RequestParam(name = "fields", required = false) final String fields,
            @RequestParam(name = "pageSize", defaultValue = "50") final int pageSize,
            @RequestParam(name = "page", defaultValue = "1") final int page,
            @RequestParam(name = "paging", defaultValue = "true") final boolean paging,
            @RequestParam(name = "filter", required = false) final List<String> filters,
            @RequestParam(name = "rootJunction", required = false) final String rootJunction,
            @RequestParam(name = "query", required = false) final String query,
            @RequestParam(name = "order", required = false) final List<String> order) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final String uri = request.getRequestURI();
        final String resource = uri.substring(uri.lastIndexOf('/') + 1);
        final String table = dedicatedTableFor(resource);
        return ResponseEntity.ok(dedicatedBody(table, resource, fields,
                filters, rootJunction, query, order, paging, page, pageSize));
    }

    @GetMapping({
            "/programRules/{uid}", "/programRuleActions/{uid}",
            "/trackedEntityAttributes/{uid}", "/programStages/{uid}",
            "/categoryOptionCombos/{uid}"
    })
    public ResponseEntity<?> dedicatedItem(
            final Authentication auth,
            final HttpServletRequest request,
            @PathVariable("uid") final String uid,
            @RequestParam(name = "fields", required = false) final String fields) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final String uri = request.getRequestURI();
        final String withoutUid = uri.substring(0, uri.lastIndexOf('/'));
        final String resource = withoutUid.substring(withoutUid.lastIndexOf('/') + 1);
        final String table = dedicatedTableFor(resource);
        try {
            final String payload = jdbc.queryForObject(
                    "SELECT payload::text FROM " + table + " WHERE dhis2_uid = ?",
                    String.class, uid);
            if (payload == null) {
                return single(auth, resource, uid, java.util.Optional.empty());
            }
            JsonNode parsed = parseJson(payload);
            if ("programRules".equals(resource) && parsed instanceof com.fasterxml.jackson.databind.node.ObjectNode obj) {
                final com.fasterxml.jackson.databind.node.ObjectNode copy =
                        (com.fasterxml.jackson.databind.node.ObjectNode) obj.deepCopy();
                hydrateShallowRefs(copy, "programRuleActions", loadPayloadMap(
                        "SELECT dhis2_uid, payload::text FROM der.metadata_program_rule_action"));
                parsed = copy;
            }
            return single(auth, resource, uid,
                    java.util.Optional.of(MetadataFilterEngine.postProcessSingle(parsed, fields)));
        } catch (final org.springframework.dao.EmptyResultDataAccessException ex) {
            return single(auth, resource, uid, java.util.Optional.empty());
        }
    }

    private static String dedicatedTableFor(final String resource) {
        return switch (resource) {
            case "programRules" -> "der.metadata_program_rule";
            case "programRuleActions" -> "der.metadata_program_rule_action";
            case "trackedEntityAttributes" -> "der.metadata_tracked_entity_attribute";
            case "programStages" -> "der.metadata_program_stage";
            case "categoryOptionCombos" -> "der.metadata_category_option_combo";
            default -> throw new IllegalStateException("no dedicated table for " + resource);
        };
    }

    private Map<String, Object> dedicatedBody(final String table,
                                               final String key,
                                               final String fields,
                                               final List<String> filters,
                                               final String rootJunction,
                                               final String query,
                                               final List<String> order,
                                               final boolean paging,
                                               final int page,
                                               final int pageSize) {
        final String orderCol = "der.metadata_program_rule_action".equals(table)
                ? "dhis2_uid" : "display_name";
        final boolean isProgramRules = "programRules".equals(key);
        final boolean hasFilters = isProgramRules
                || (filters != null && !filters.isEmpty())
                || (query != null && !query.isBlank())
                || (order != null && !order.isEmpty())
                || !paging;
        if (!hasFilters) {
            final int safeSize = Math.max(1, Math.min(pageSize, 500));
            final int safePage = Math.max(1, page);
            final Integer totalBoxed = jdbc.queryForObject(
                    "SELECT count(*) FROM " + table, Integer.class);
            final int total = totalBoxed == null ? 0 : totalBoxed;
            final List<String> rows = jdbc.queryForList(
                    "SELECT payload::text FROM " + table
                            + " ORDER BY " + orderCol + " LIMIT ? OFFSET ?",
                    String.class, safeSize, (safePage - 1) * safeSize);
            final List<JsonNode> payloads = new ArrayList<>(rows.size());
            for (final String r : rows) {
                payloads.add(parseJson(r));
            }
            final Map<String, Object> pager = new LinkedHashMap<>();
            pager.put("page", safePage);
            pager.put("pageSize", safeSize);
            pager.put("total", total);
            pager.put("pageCount", (int) Math.ceil(total / (double) safeSize));
            final Map<String, Object> body = new LinkedHashMap<>();
            body.put("pager", pager);
            body.put(key, MetadataFilterEngine.postProcess(payloads, fields));
            return body;
        }
        final List<String> rows = jdbc.queryForList(
                "SELECT payload::text FROM " + table + " ORDER BY " + orderCol,
                String.class);
        final Map<String, JsonNode> ruleActionsById = isProgramRules
                ? loadPayloadMap("SELECT dhis2_uid, payload::text FROM der.metadata_program_rule_action")
                : Map.of();
        final List<JsonNode> payloads = new ArrayList<>(rows.size());
        for (final String r : rows) {
            final JsonNode parsed = parseJson(r);
            if (isProgramRules && parsed.isObject() && !ruleActionsById.isEmpty()) {
                final com.fasterxml.jackson.databind.node.ObjectNode copy =
                        (com.fasterxml.jackson.databind.node.ObjectNode) parsed.deepCopy();
                hydrateShallowRefs(copy, "programRuleActions", ruleActionsById);
                payloads.add(copy);
            } else {
                payloads.add(parsed);
            }
        }
        List<JsonNode> filtered = MetadataFilterEngine.filter(payloads, filters, rootJunction, query);
        filtered = MetadataFilterEngine.sort(filtered, order);
        filtered = MetadataFilterEngine.postProcess(filtered, fields);
        return MetadataFilterEngine.paginate(key, filtered, paging, page, pageSize);
    }

    /**
     * Extract real DHIS2 options from mirrored {@code optionSets} in
     * {@code der.metadata_catalog_item}, attaching {@code optionSet: {id, displayName}}
     * so Capture, Line Listing, Data Visualizer, and Aggregate Data Entry
     * dropdown queries ({@code filter=optionSet.id:in:[...]}) return real values.
     */
    @GetMapping("/options")
    public ResponseEntity<Map<String, Object>> options(
            final Authentication auth,
            @RequestParam(name = "fields", required = false) final String fields,
            @RequestParam(name = "pageSize", defaultValue = "50") final int pageSize,
            @RequestParam(name = "page", defaultValue = "1") final int page,
            @RequestParam(name = "paging", defaultValue = "true") final boolean paging,
            @RequestParam(name = "filter", required = false) final List<String> filters,
            @RequestParam(name = "rootJunction", required = false) final String rootJunction,
            @RequestParam(name = "query", required = false) final String query,
            @RequestParam(name = "order", required = false) final List<String> order) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final List<JsonNode> allOptions = extractAllOptions();
        List<JsonNode> filtered = MetadataFilterEngine.filter(allOptions, filters, rootJunction, query);
        filtered = MetadataFilterEngine.sort(filtered, order);
        filtered = MetadataFilterEngine.postProcess(filtered, fields);
        return ResponseEntity.ok(MetadataFilterEngine.paginate(
                "options", filtered, paging, page, pageSize));
    }

    @GetMapping("/options/{uid}")
    public ResponseEntity<?> optionByUid(
            final Authentication auth,
            @PathVariable("uid") final String uid,
            @RequestParam(name = "fields", required = false) final String fields) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        for (final JsonNode opt : extractAllOptions()) {
            if (uid.equals(opt.path("id").asText(""))) {
                return ResponseEntity.ok(MetadataFilterEngine.postProcessSingle(opt, fields));
            }
        }
        return single(auth, "option", uid, java.util.Optional.empty());
    }

    private List<JsonNode> extractAllOptions() {
        final List<JsonNode> out = new ArrayList<>();
        try {
            final List<String> sets = jdbc.queryForList(
                    "SELECT payload::text FROM der.metadata_catalog_item "
                            + "WHERE resource = 'optionSets' ORDER BY display_name",
                    String.class);
            for (final String raw : sets) {
                final JsonNode os = parseJson(raw);
                final String osId = os.path("id").asText("");
                final String osName = os.path("displayName").asText(os.path("name").asText(osId));
                final JsonNode opts = os.get("options");
                if (opts == null || !opts.isArray()) {
                    continue;
                }
                for (final JsonNode opt : opts) {
                    if (opt instanceof com.fasterxml.jackson.databind.node.ObjectNode obj) {
                        final com.fasterxml.jackson.databind.node.ObjectNode copy =
                                (com.fasterxml.jackson.databind.node.ObjectNode) obj.deepCopy();
                        if (!copy.has("optionSet") && !osId.isEmpty()) {
                            copy.set("optionSet", SHARED_MAPPER.createObjectNode()
                                    .put("id", osId).put("displayName", osName));
                        }
                        out.add(copy);
                    }
                }
            }
        } catch (final RuntimeException ignored) {
            // catalog empty or mocked
        }
        return out;
    }

    @GetMapping("/categoryCombos/{uid}/categoryOptionCombos")
    public ResponseEntity<Map<String, Object>> categoryOptionCombosForCombo(
            final Authentication auth,
            @PathVariable("uid") final String uid) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final List<JsonNode> matched = new ArrayList<>();
        try {
            final List<String> rows = jdbc.queryForList(
                    "SELECT payload::text FROM der.metadata_category_option_combo "
                            + "WHERE payload->'categoryCombo'->>'id' = ? ORDER BY display_name",
                    String.class, uid);
            for (final String r : rows) {
                matched.add(parseJson(r));
            }
        } catch (final RuntimeException ignored) {
            // fallback empty
        }
        return ResponseEntity.ok(Map.of("categoryOptionCombos", matched));
    }

    /** DataSet sections extracted from mirrored dataSets + catalog. */
    @GetMapping("/sections")
    public ResponseEntity<Map<String, Object>> sections(
            final Authentication auth,
            @RequestParam(name = "fields", required = false) final String fields,
            @RequestParam(name = "pageSize", defaultValue = "50") final int pageSize,
            @RequestParam(name = "page", defaultValue = "1") final int page,
            @RequestParam(name = "paging", defaultValue = "true") final boolean paging,
            @RequestParam(name = "filter", required = false) final List<String> filters,
            @RequestParam(name = "rootJunction", required = false) final String rootJunction,
            @RequestParam(name = "query", required = false) final String query,
            @RequestParam(name = "order", required = false) final List<String> order) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final List<JsonNode> all = extractAllSections();
        List<JsonNode> filtered = MetadataFilterEngine.filter(all, filters, rootJunction, query);
        filtered = MetadataFilterEngine.sort(filtered, order);
        filtered = MetadataFilterEngine.postProcess(filtered, fields);
        return ResponseEntity.ok(MetadataFilterEngine.paginate(
                "sections", filtered, paging, page, pageSize));
    }

    @GetMapping("/sections/{uid}")
    public ResponseEntity<?> sectionByUid(
            final Authentication auth,
            @PathVariable("uid") final String uid) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        for (final JsonNode sec : extractAllSections()) {
            if (uid.equals(sec.path("id").asText(""))) {
                return ResponseEntity.ok(sec);
            }
        }
        return single(auth, "section", uid, java.util.Optional.empty());
    }

    private List<JsonNode> extractAllSections() {
        final List<JsonNode> out = new ArrayList<>();
        final java.util.Set<String> seen = new java.util.HashSet<>();
        for (final var ds : mirror.findAllDataSets()) {
            final JsonNode secs = ds.payload().get("sections");
            if (secs == null || !secs.isArray()) {
                continue;
            }
            for (final JsonNode sec : secs) {
                final String sid = sec.path("id").asText("");
                if (sid.isEmpty() || !seen.add(sid)) {
                    continue;
                }
                if (sec instanceof com.fasterxml.jackson.databind.node.ObjectNode obj) {
                    final com.fasterxml.jackson.databind.node.ObjectNode copy =
                            (com.fasterxml.jackson.databind.node.ObjectNode) obj.deepCopy();
                    if (!copy.has("dataSet")) {
                        copy.set("dataSet", SHARED_MAPPER.createObjectNode()
                                .put("id", ds.dhis2Uid())
                                .put("displayName", ds.displayName()));
                    }
                    out.add(copy);
                }
            }
        }
        return out;
    }

    // ─── Catalog-backed resources (V030 der-2.0.17) ──────────────────

    @GetMapping({
            "/optionSets", "/optionGroups", "/optionGroupSets",
            "/categories", "/categoryCombos",
            "/categoryOptions", "/categoryOptionGroups",
            "/categoryOptionGroupSets",
            "/programIndicators", "/programIndicatorGroups", "/programRuleVariables",
            "/programSections",
            "/programStageSections", "/programNotificationTemplates",
            "/relationshipTypes",
            "/indicators", "/indicatorTypes", "/indicatorGroups", "/indicatorGroupSets",
            "/legendSets", "/constants", "/predictors", "/predictorGroups",
            "/dataElementGroups", "/dataElementGroupSets",
            "/validationRules", "/validationRuleGroups", "/validationNotificationTemplates",
            "/organisationUnitGroups", "/organisationUnitGroupSets", "/organisationUnitLevels",
            "/userGroups", "/userRoles",
            "/attributes", "/documents",
            "/sqlViews", "/dataEntryForms"
    })
    public ResponseEntity<Map<String, Object>> catalogList(
            final Authentication auth,
            final HttpServletRequest request,
            @RequestParam(name = "fields", required = false) final String fields,
            @RequestParam(name = "pageSize", defaultValue = "50") final int pageSize,
            @RequestParam(name = "page", defaultValue = "1") final int page,
            @RequestParam(name = "paging", defaultValue = "true") final boolean paging,
            @RequestParam(name = "filter", required = false) final List<String> filters,
            @RequestParam(name = "rootJunction", required = false) final String rootJunction,
            @RequestParam(name = "query", required = false) final String query,
            @RequestParam(name = "order", required = false) final List<String> order) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final String uri = request.getRequestURI();
        final String resource = uri.substring(uri.lastIndexOf('/') + 1);
        return ResponseEntity.ok(catalogBody(resource, fields,
                filters, rootJunction, query, order, paging, page, pageSize));
    }

    @GetMapping({
            "/optionSets/{uid}", "/optionGroups/{uid}", "/optionGroupSets/{uid}",
            "/categories/{uid}", "/categoryCombos/{uid}",
            "/categoryOptions/{uid}", "/categoryOptionGroups/{uid}",
            "/categoryOptionGroupSets/{uid}",
            "/programIndicators/{uid}", "/programIndicatorGroups/{uid}", "/programRuleVariables/{uid}",
            "/programSections/{uid}",
            "/programStageSections/{uid}", "/programNotificationTemplates/{uid}",
            "/relationshipTypes/{uid}",
            "/indicators/{uid}", "/indicatorTypes/{uid}",
            "/indicatorGroups/{uid}", "/indicatorGroupSets/{uid}",
            "/legendSets/{uid}", "/constants/{uid}",
            "/predictors/{uid}", "/predictorGroups/{uid}",
            "/dataElementGroups/{uid}", "/dataElementGroupSets/{uid}",
            "/validationRules/{uid}", "/validationRuleGroups/{uid}",
            "/validationNotificationTemplates/{uid}",
            "/organisationUnitGroups/{uid}", "/organisationUnitGroupSets/{uid}",
            "/organisationUnitLevels/{uid}",
            "/userGroups/{uid}", "/userRoles/{uid}",
            "/attributes/{uid}", "/documents/{uid}",
            "/sqlViews/{uid}", "/dataEntryForms/{uid}"
            // dashboards/{uid}, visualizations/{uid}, maps/{uid},
            // reports/{uid}, eventReports/{uid}, eventCharts/{uid},
            // charts/{uid} moved to AnalyticsArtifactsController.
    })
    public ResponseEntity<JsonNode> catalogItem(final Authentication auth,
                                                 final HttpServletRequest request,
                                                 @PathVariable final String uid,
                                                 @RequestParam(name = "fields", required = false)
                                                     final String fields) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final String uri = request.getRequestURI();
        final String withoutUid = uri.substring(0, uri.lastIndexOf('/'));
        final String resource = withoutUid.substring(withoutUid.lastIndexOf('/') + 1);
        try {
            final String payload = jdbc.queryForObject(
                    "SELECT payload::text FROM der.metadata_catalog_item "
                            + "WHERE resource = ? AND dhis2_uid = ?",
                    String.class, resource, uid);
            if (payload == null) {
                return ResponseEntity.notFound().build();
            }
            final JsonNode parsed = parseJson(payload);
            final JsonNode normalized;
            if ("optionSets".equals(resource)) {
                normalized = normalizeOptionSet(parsed);
            } else if ("categoryCombos".equals(resource)) {
                normalized = hydrateCategoryCombo(parsed);
            } else {
                normalized = parsed;
            }
            return ResponseEntity.ok(MetadataFilterEngine.postProcessSingle(normalized, fields));
        } catch (final org.springframework.dao.EmptyResultDataAccessException ex) {
            if ("categories".equals(resource)) {
                for (final JsonNode combo : loadCatalogMap("categoryCombos").values()) {
                    final JsonNode cats = combo.get("categories");
                    if (cats != null && cats.isArray()) {
                        for (final JsonNode cat : cats) {
                            if (uid.equals(cat.path("id").asText(""))) {
                                return ResponseEntity.ok(
                                        MetadataFilterEngine.postProcessSingle(cat, fields));
                            }
                        }
                    }
                }
            }
            return ResponseEntity.notFound().build();
        }
    }

    @PostMapping(path = {
            "/optionSets", "/optionGroups", "/optionGroupSets",
            "/categories", "/categoryCombos",
            "/categoryOptions", "/categoryOptionGroups",
            "/categoryOptionGroupSets",
            "/programIndicators", "/programIndicatorGroups", "/programRuleVariables",
            "/programSections",
            "/programStageSections", "/programNotificationTemplates",
            "/relationshipTypes",
            "/indicators", "/indicatorTypes", "/indicatorGroups", "/indicatorGroupSets",
            "/legendSets", "/constants", "/predictors", "/predictorGroups",
            "/dataElementGroups", "/dataElementGroupSets",
            "/validationRules", "/validationRuleGroups", "/validationNotificationTemplates",
            "/organisationUnitGroups", "/organisationUnitGroupSets", "/organisationUnitLevels",
            "/userGroups", "/userRoles",
            "/attributes", "/documents",
            "/sqlViews", "/dataEntryForms"
    }, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> createCatalogItem(
            final Authentication auth,
            final HttpServletRequest request,
            @RequestBody final Map<String, Object> body) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final String uri = request.getRequestURI();
        final String resource = uri.substring(uri.lastIndexOf('/') + 1);
        final String uid = body.get("id") instanceof String s && !s.isBlank()
                ? s : MetadataDiscoveryController.generateUid();
        return upsertCatalogItem(resource, uid, body, true);
    }

    @PutMapping(path = {
            "/optionSets/{uid}", "/optionGroups/{uid}", "/optionGroupSets/{uid}",
            "/categories/{uid}", "/categoryCombos/{uid}",
            "/categoryOptions/{uid}", "/categoryOptionGroups/{uid}",
            "/categoryOptionGroupSets/{uid}",
            "/programIndicators/{uid}", "/programIndicatorGroups/{uid}", "/programRuleVariables/{uid}",
            "/programSections/{uid}",
            "/programStageSections/{uid}", "/programNotificationTemplates/{uid}",
            "/relationshipTypes/{uid}",
            "/indicators/{uid}", "/indicatorTypes/{uid}",
            "/indicatorGroups/{uid}", "/indicatorGroupSets/{uid}",
            "/legendSets/{uid}", "/constants/{uid}",
            "/predictors/{uid}", "/predictorGroups/{uid}",
            "/dataElementGroups/{uid}", "/dataElementGroupSets/{uid}",
            "/validationRules/{uid}", "/validationRuleGroups/{uid}",
            "/validationNotificationTemplates/{uid}",
            "/organisationUnitGroups/{uid}", "/organisationUnitGroupSets/{uid}",
            "/organisationUnitLevels/{uid}",
            "/userGroups/{uid}", "/userRoles/{uid}",
            "/attributes/{uid}", "/documents/{uid}",
            "/sqlViews/{uid}", "/dataEntryForms/{uid}"
    }, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> updateCatalogItem(
            final Authentication auth,
            final HttpServletRequest request,
            @PathVariable final String uid,
            @RequestBody final Map<String, Object> body) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final String uri = request.getRequestURI();
        final String withoutUid = uri.substring(0, uri.lastIndexOf('/'));
        final String resource = withoutUid.substring(withoutUid.lastIndexOf('/') + 1);
        return upsertCatalogItem(resource, uid, body, false);
    }

    @PatchMapping(path = {
            "/optionSets/{uid}", "/optionGroups/{uid}", "/optionGroupSets/{uid}",
            "/categories/{uid}", "/categoryCombos/{uid}",
            "/categoryOptions/{uid}", "/categoryOptionGroups/{uid}",
            "/categoryOptionGroupSets/{uid}",
            "/programIndicators/{uid}", "/programIndicatorGroups/{uid}", "/programRuleVariables/{uid}",
            "/programSections/{uid}",
            "/programStageSections/{uid}", "/programNotificationTemplates/{uid}",
            "/relationshipTypes/{uid}",
            "/indicators/{uid}", "/indicatorTypes/{uid}",
            "/indicatorGroups/{uid}", "/indicatorGroupSets/{uid}",
            "/legendSets/{uid}", "/constants/{uid}",
            "/predictors/{uid}", "/predictorGroups/{uid}",
            "/dataElementGroups/{uid}", "/dataElementGroupSets/{uid}",
            "/validationRules/{uid}", "/validationRuleGroups/{uid}",
            "/validationNotificationTemplates/{uid}",
            "/organisationUnitGroups/{uid}", "/organisationUnitGroupSets/{uid}",
            "/organisationUnitLevels/{uid}",
            "/userGroups/{uid}", "/userRoles/{uid}",
            "/attributes/{uid}", "/documents/{uid}",
            "/sqlViews/{uid}", "/dataEntryForms/{uid}"
    }, consumes = {MediaType.APPLICATION_JSON_VALUE, "application/json-patch+json"})
    @SuppressWarnings("unchecked")
    public ResponseEntity<Map<String, Object>> patchCatalogItem(
            final Authentication auth,
            final HttpServletRequest request,
            @PathVariable final String uid,
            @RequestBody(required = false) final Object patchBody) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final String uri = request.getRequestURI();
        final String withoutUid = uri.substring(0, uri.lastIndexOf('/'));
        final String resource = withoutUid.substring(withoutUid.lastIndexOf('/') + 1);
        final Map<String, Object> merged = new LinkedHashMap<>();
        try {
            final String existing = jdbc.queryForObject(
                    "SELECT payload::text FROM der.metadata_catalog_item "
                            + "WHERE resource = ? AND dhis2_uid = ?",
                    String.class, resource, uid);
            if (existing != null) {
                merged.putAll(SHARED_MAPPER.readValue(existing, Map.class));
            }
        } catch (final Exception ignored) {
            // create if absent
        }
        if (merged.isEmpty()) {
            return ResponseEntity.status(404).body(Map.of(
                    "httpStatus", "NotFound", "httpStatusCode", 404,
                    "status", "ERROR", "message", resource + " " + uid + " not found"));
        }
        if (patchBody instanceof Map<?, ?> mapPatch) {
            mapPatch.forEach((k, v) -> merged.put(String.valueOf(k), v));
        } else if (patchBody instanceof List<?> ops) {
            for (final Object rawOp : ops) {
                if (rawOp instanceof Map<?, ?> op) {
                    final String opName = String.valueOf(op.get("op"));
                    final String path = String.valueOf(op.get("path")).replaceFirst("^/", "");
                    if (!path.isEmpty()) {
                        applyNestedJsonPatch(merged, path.split("/"), opName, op.get("value"));
                    }
                }
            }
        }
        return upsertCatalogItem(resource, uid, merged, false);
    }

    @SuppressWarnings("unchecked")
    private static void applyNestedJsonPatch(final Map<String, Object> root,
                                             final String[] segments,
                                             final String op,
                                             final Object value) {
        Map<String, Object> cur = root;
        for (int i = 0; i < segments.length - 1; i++) {
            final String seg = segments[i];
            final Object next = cur.get(seg);
            if (next instanceof Map<?, ?> m) {
                final Map<String, Object> copy = new LinkedHashMap<>();
                m.forEach((k, v) -> copy.put(String.valueOf(k), v));
                cur.put(seg, copy);
                cur = copy;
            } else {
                final Map<String, Object> created = new LinkedHashMap<>();
                cur.put(seg, created);
                cur = created;
            }
        }
        final String leaf = segments[segments.length - 1];
        if ("remove".equals(op)) {
            cur.remove(leaf);
        } else if ("add".equals(op) || "replace".equals(op)) {
            cur.put(leaf, value);
        }
    }

    private JsonNode hydrateCategoryCombo(final JsonNode combo) {
        if (combo == null || !combo.isObject()) {
            return combo;
        }
        final String uid = combo.path("id").asText("");
        if (uid.isEmpty()) {
            return combo;
        }
        final com.fasterxml.jackson.databind.node.ObjectNode copy =
                (com.fasterxml.jackson.databind.node.ObjectNode) combo.deepCopy();
        try {
            final List<String> cocRows = jdbc.queryForList(
                    "SELECT payload::text FROM der.metadata_category_option_combo "
                            + "WHERE payload->'categoryCombo'->>'id' = ? ORDER BY display_name",
                    String.class, uid);
            if (!cocRows.isEmpty()) {
                final com.fasterxml.jackson.databind.node.ArrayNode arr = SHARED_MAPPER.createArrayNode();
                for (final String r : cocRows) {
                    arr.add(parseJson(r));
                }
                copy.set("categoryOptionCombos", arr);
            }
        } catch (final RuntimeException ignored) {
            // mock tests
        }
        return copy;
    }

    @DeleteMapping({
            "/optionSets/{uid}", "/optionGroups/{uid}", "/optionGroupSets/{uid}",
            "/categories/{uid}", "/categoryCombos/{uid}",
            "/categoryOptions/{uid}", "/categoryOptionGroups/{uid}",
            "/categoryOptionGroupSets/{uid}",
            "/programIndicators/{uid}", "/programIndicatorGroups/{uid}", "/programRuleVariables/{uid}",
            "/programSections/{uid}",
            "/programStageSections/{uid}", "/programNotificationTemplates/{uid}",
            "/relationshipTypes/{uid}",
            "/indicators/{uid}", "/indicatorTypes/{uid}",
            "/indicatorGroups/{uid}", "/indicatorGroupSets/{uid}",
            "/legendSets/{uid}", "/constants/{uid}",
            "/predictors/{uid}", "/predictorGroups/{uid}",
            "/dataElementGroups/{uid}", "/dataElementGroupSets/{uid}",
            "/validationRules/{uid}", "/validationRuleGroups/{uid}",
            "/validationNotificationTemplates/{uid}",
            "/organisationUnitGroups/{uid}", "/organisationUnitGroupSets/{uid}",
            "/organisationUnitLevels/{uid}",
            "/userGroups/{uid}", "/userRoles/{uid}",
            "/attributes/{uid}", "/documents/{uid}",
            "/sqlViews/{uid}", "/dataEntryForms/{uid}"
    })
    public ResponseEntity<Map<String, Object>> deleteCatalogItem(
            final Authentication auth,
            final HttpServletRequest request,
            @PathVariable final String uid) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final String uri = request.getRequestURI();
        final String withoutUid = uri.substring(0, uri.lastIndexOf('/'));
        final String resource = withoutUid.substring(withoutUid.lastIndexOf('/') + 1);
        jdbc.update("DELETE FROM der.metadata_catalog_item WHERE resource = ? AND dhis2_uid = ?",
                resource, uid);
        return ResponseEntity.ok(Map.of(
                "httpStatus", "OK",
                "httpStatusCode", 200,
                "status", "OK",
                "response", Map.of("uid", uid)));
    }

    private ResponseEntity<Map<String, Object>> upsertCatalogItem(
            final String resource, final String uid,
            final Map<String, Object> body, final boolean created) {
        final Map<String, Object> clean = new LinkedHashMap<>(body);
        clean.put("id", uid);
        final String displayName = clean.get("displayName") instanceof String dn && !dn.isBlank()
                ? dn : clean.get("name") instanceof String n && !n.isBlank() ? n : uid;
        clean.putIfAbsent("displayName", displayName);
        clean.putIfAbsent("name", displayName);
        final String now = java.time.Instant.now().toString();
        clean.putIfAbsent("created", now);
        clean.put("lastUpdated", now);
        clean.putIfAbsent("access", Map.of(
                "read", true, "update", true, "write", true,
                "delete", true, "manage", true, "externalize", false));
        try {
            final String json = SHARED_MAPPER.writeValueAsString(clean);
            jdbc.update(
                    "INSERT INTO der.metadata_catalog_item "
                            + "(resource, dhis2_uid, display_name, payload) "
                            + "VALUES (?, ?, ?, ?::jsonb) "
                            + "ON CONFLICT (resource, dhis2_uid) DO UPDATE SET "
                            + "display_name = EXCLUDED.display_name, "
                            + "payload = EXCLUDED.payload, "
                            + "last_seen_at = now()",
                    resource, uid, displayName, json);
        } catch (final Exception ex) {
            throw new IllegalStateException("failed to persist catalog item " + resource + "/" + uid, ex);
        }
        return ResponseEntity.status(created ? 201 : 200).body(Map.of(
                "httpStatus", created ? "Created" : "OK",
                "httpStatusCode", created ? 201 : 200,
                "status", "OK",
                "response", Map.of("uid", uid)));
    }

    /**
     * Ensure every OptionSet and every nested Option carries {@code translations: []}
     * and {@code attributeValues: []} arrays plus a numeric {@code version}. DHIS2
     * Capture's {@code OptionSetFactory._getTranslation} calls {@code opt.translations.find(...)}
     * unconditionally when {@code uiLocale} is set.
     */
    private static JsonNode normalizeOptionSet(final JsonNode parsed) {
        if (parsed == null || !parsed.isObject()) {
            return parsed;
        }
        final com.fasterxml.jackson.databind.node.ObjectNode copy =
                (com.fasterxml.jackson.databind.node.ObjectNode) parsed.deepCopy();
        if (!copy.hasNonNull("version")) {
            copy.put("version", 1);
        }
        if (!copy.has("translations") || !copy.get("translations").isArray()) {
            copy.set("translations", SHARED_MAPPER.createArrayNode());
        }
        if (!copy.has("attributeValues") || !copy.get("attributeValues").isArray()) {
            copy.set("attributeValues", SHARED_MAPPER.createArrayNode());
        }
        final JsonNode opts = copy.get("options");
        if (opts instanceof com.fasterxml.jackson.databind.node.ArrayNode) {
            final com.fasterxml.jackson.databind.node.ArrayNode normOpts =
                    SHARED_MAPPER.createArrayNode();
            for (final JsonNode opt : opts) {
                if (opt != null && opt.isObject()) {
                    final com.fasterxml.jackson.databind.node.ObjectNode oCopy =
                            (com.fasterxml.jackson.databind.node.ObjectNode) opt.deepCopy();
                    if (!oCopy.has("translations") || !oCopy.get("translations").isArray()) {
                        oCopy.set("translations", SHARED_MAPPER.createArrayNode());
                    }
                    if (!oCopy.has("attributeValues") || !oCopy.get("attributeValues").isArray()) {
                        oCopy.set("attributeValues", SHARED_MAPPER.createArrayNode());
                    }
                    normOpts.add(oCopy);
                }
            }
            copy.set("options", normOpts);
        } else {
            copy.set("options", SHARED_MAPPER.createArrayNode());
        }
        return copy;
    }

    private Map<String, Object> catalogBody(final String resource,
                                             final String fields,
                                             final List<String> filters,
                                             final String rootJunction,
                                             final String query,
                                             final List<String> order,
                                             final boolean paging,
                                             final int page,
                                             final int pageSize) {
        final boolean isIndicators = "indicators".equals(resource);
        final boolean isProgramIndicators = "programIndicators".equals(resource);
        final boolean isCategoryCombos = "categoryCombos".equals(resource);
        final boolean isCategories = "categories".equals(resource);
        final boolean isOptionSets = "optionSets".equals(resource);
        final boolean needsEnrichment = isIndicators || isProgramIndicators
                || isCategoryCombos || isCategories || isOptionSets;
        final boolean hasFilters = needsEnrichment
                || (filters != null && !filters.isEmpty())
                || (query != null && !query.isBlank())
                || (order != null && !order.isEmpty())
                || !paging;
        if (!hasFilters) {
            final int safeSize = Math.max(1, Math.min(pageSize, 500));
            final int safePage = Math.max(1, page);
            final Integer totalBoxed = jdbc.queryForObject(
                    "SELECT count(*) FROM der.metadata_catalog_item WHERE resource = ?",
                    Integer.class, resource);
            final int total = totalBoxed == null ? 0 : totalBoxed;
            final List<String> rows = jdbc.queryForList(
                    "SELECT payload::text FROM der.metadata_catalog_item "
                            + "WHERE resource = ? ORDER BY display_name "
                            + "LIMIT ? OFFSET ?",
                    String.class, resource, safeSize, (safePage - 1) * safeSize);
            final List<JsonNode> payloads = new ArrayList<>(rows.size());
            for (final String r : rows) {
                payloads.add(parseJson(r));
            }
            final Map<String, Object> pager = new LinkedHashMap<>();
            pager.put("page", safePage);
            pager.put("pageSize", safeSize);
            pager.put("total", total);
            pager.put("pageCount", (int) Math.ceil(total / (double) safeSize));
            final Map<String, Object> body = new LinkedHashMap<>();
            body.put("pager", pager);
            body.put(resource, MetadataFilterEngine.postProcess(payloads, fields));
            return body;
        }
        final List<String> rows = jdbc.queryForList(
                "SELECT payload::text FROM der.metadata_catalog_item "
                        + "WHERE resource = ? ORDER BY display_name",
                String.class, resource);
        final Map<String, List<String>> indGroups = isIndicators
                ? loadCatalogGroupMemberships("indicatorGroups", "indicators")
                : Map.of();
        final Map<String, List<String>> piGroups = isProgramIndicators
                ? loadCatalogGroupMemberships("programIndicatorGroups", "programIndicators")
                : Map.of();
        final Map<String, JsonNode> categoriesById = isCategoryCombos
                ? loadCatalogMap("categories") : Map.of();
        final Map<String, List<JsonNode>> cocsByCombo = isCategoryCombos
                ? loadCocsByComboMap() : Map.of();
        final Map<String, JsonNode> catOptsById = isCategories
                ? loadCatalogMap("categoryOptions") : Map.of();
        final List<JsonNode> payloads = new ArrayList<>(rows.size());
        for (final String r : rows) {
            final JsonNode parsed = parseJson(r);
            if (isOptionSets && parsed.isObject()) {
                payloads.add(normalizeOptionSet(parsed));
            } else if (isIndicators && parsed.isObject()) {
                final com.fasterxml.jackson.databind.node.ObjectNode copy =
                        (com.fasterxml.jackson.databind.node.ObjectNode) parsed.deepCopy();
                final String uid = copy.path("id").asText("");
                if (!copy.has("dimensionItem") && !uid.isEmpty()) {
                    copy.put("dimensionItem", uid);
                }
                if (!copy.has("dimensionItemType")) {
                    copy.put("dimensionItemType", "INDICATOR");
                }
                final List<String> gids = indGroups.get(uid);
                if (gids != null && !gids.isEmpty()
                        && (!copy.has("indicatorGroups") || copy.get("indicatorGroups").isEmpty())) {
                    final com.fasterxml.jackson.databind.node.ArrayNode arr = SHARED_MAPPER.createArrayNode();
                    for (final String gid : gids) {
                        arr.add(SHARED_MAPPER.createObjectNode().put("id", gid));
                    }
                    copy.set("indicatorGroups", arr);
                }
                payloads.add(copy);
            } else if (isProgramIndicators && parsed.isObject()) {
                final com.fasterxml.jackson.databind.node.ObjectNode copy =
                        (com.fasterxml.jackson.databind.node.ObjectNode) parsed.deepCopy();
                final String uid = copy.path("id").asText("");
                if (!copy.has("dimensionItem") && !uid.isEmpty()) {
                    copy.put("dimensionItem", uid);
                }
                if (!copy.has("dimensionItemType")) {
                    copy.put("dimensionItemType", "PROGRAM_INDICATOR");
                }
                final String progId = copy.path("program").path("id").asText("");
                if (!progId.isEmpty() && !copy.has("programId")) {
                    copy.put("programId", progId);
                }
                final List<String> gids = piGroups.get(uid);
                if (gids != null && !gids.isEmpty()
                        && (!copy.has("programIndicatorGroups")
                                || copy.get("programIndicatorGroups").isEmpty())) {
                    final com.fasterxml.jackson.databind.node.ArrayNode arr = SHARED_MAPPER.createArrayNode();
                    for (final String gid : gids) {
                        arr.add(SHARED_MAPPER.createObjectNode().put("id", gid));
                    }
                    copy.set("programIndicatorGroups", arr);
                }
                payloads.add(copy);
            } else if (isCategoryCombos && parsed.isObject()) {
                final com.fasterxml.jackson.databind.node.ObjectNode copy =
                        (com.fasterxml.jackson.databind.node.ObjectNode) parsed.deepCopy();
                final String uid = copy.path("id").asText("");
                hydrateShallowRefs(copy, "categories", categoriesById);
                final List<JsonNode> cocs = cocsByCombo.get(uid);
                if (cocs != null && !cocs.isEmpty()
                        && (!copy.has("categoryOptionCombos")
                                || copy.get("categoryOptionCombos").isEmpty())) {
                    final com.fasterxml.jackson.databind.node.ArrayNode arr = SHARED_MAPPER.createArrayNode();
                    for (final JsonNode coc : cocs) {
                        arr.add(coc);
                    }
                    copy.set("categoryOptionCombos", arr);
                }
                payloads.add(copy);
            } else if (isCategories && parsed.isObject()) {
                final com.fasterxml.jackson.databind.node.ObjectNode copy =
                        (com.fasterxml.jackson.databind.node.ObjectNode) parsed.deepCopy();
                hydrateShallowRefs(copy, "categoryOptions", catOptsById);
                payloads.add(copy);
            } else {
                payloads.add(parsed);
            }
        }
        // Fallback: when categories wasn't synced as a standalone catalog table,
        // synthesize unique categories embedded inside mirrored categoryCombos
        // so Capture, Data Entry, Data Visualizer, and Maintenance resolve them.
        if (isCategories && payloads.isEmpty()) {
            final Map<String, JsonNode> synthesized = new LinkedHashMap<>();
            for (final JsonNode combo : loadCatalogMap("categoryCombos").values()) {
                final JsonNode cats = combo.get("categories");
                if (cats != null && cats.isArray()) {
                    for (final JsonNode cat : cats) {
                        final String cid = cat.path("id").asText("");
                        if (!cid.isEmpty() && !synthesized.containsKey(cid) && cat.isObject()) {
                            final com.fasterxml.jackson.databind.node.ObjectNode cCopy =
                                    (com.fasterxml.jackson.databind.node.ObjectNode) cat.deepCopy();
                            hydrateShallowRefs(cCopy, "categoryOptions", catOptsById);
                            synthesized.put(cid, cCopy);
                        }
                    }
                }
            }
            payloads.addAll(synthesized.values());
        }
        List<JsonNode> filtered = MetadataFilterEngine.filter(payloads, filters, rootJunction, query);
        filtered = MetadataFilterEngine.sort(filtered, order);
        filtered = MetadataFilterEngine.postProcess(filtered, fields);
        return MetadataFilterEngine.paginate(resource, filtered, paging, page, pageSize);
    }

    private Map<String, List<String>> loadDataSetMembershipsByDataElement() {
        final Map<String, List<String>> reverse = new LinkedHashMap<>();
        try {
            for (final var ds : mirror.findAllDataSets()) {
                final String dsId = ds.dhis2Uid();
                final JsonNode dses = ds.payload().get("dataSetElements");
                if (dsId == null || dsId.isEmpty() || dses == null || !dses.isArray()) {
                    continue;
                }
                for (final JsonNode dse : dses) {
                    final String deId = dse.path("dataElement").path("id").asText("");
                    if (!deId.isEmpty()) {
                        reverse.computeIfAbsent(deId, k -> new ArrayList<>()).add(dsId);
                    }
                }
            }
        } catch (final Exception ignored) {
            // empty in mock tests
        }
        return reverse;
    }

    private Map<String, JsonNode> loadCatalogMap(final String resource) {
        final Map<String, JsonNode> map = new LinkedHashMap<>();
        try {
            final List<String> rows = jdbc.queryForList(
                    "SELECT payload::text FROM der.metadata_catalog_item WHERE resource = ?",
                    String.class, resource);
            for (final String r : rows) {
                final JsonNode n = parseJson(r);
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

    private Map<String, List<JsonNode>> loadCocsByComboMap() {
        final Map<String, List<JsonNode>> map = new LinkedHashMap<>();
        try {
            final List<String> rows = jdbc.queryForList(
                    "SELECT payload::text FROM der.metadata_category_option_combo ORDER BY display_name",
                    String.class);
            for (final String r : rows) {
                final JsonNode n = parseJson(r);
                final String ccId = n.path("categoryCombo").path("id").asText("");
                if (!ccId.isEmpty()) {
                    map.computeIfAbsent(ccId, k -> new ArrayList<>()).add(n);
                }
            }
        } catch (final Exception ignored) {
            // empty in mock tests
        }
        return map;
    }

    private static void hydrateShallowRefs(final com.fasterxml.jackson.databind.node.ObjectNode target,
                                           final String arrayField,
                                           final Map<String, JsonNode> fullById) {
        if (fullById.isEmpty()) {
            return;
        }
        final JsonNode refs = target.get(arrayField);
        if (refs == null || !refs.isArray() || refs.isEmpty()) {
            return;
        }
        final com.fasterxml.jackson.databind.node.ArrayNode hydrated = SHARED_MAPPER.createArrayNode();
        boolean changed = false;
        for (final JsonNode ref : refs) {
            final String id = ref.path("id").asText("");
            final JsonNode full = fullById.get(id);
            if (full != null && !ref.has("displayName") && !ref.has("name")) {
                hydrated.add(full);
                changed = true;
            } else {
                hydrated.add(ref);
            }
        }
        if (changed) {
            target.set(arrayField, hydrated);
        }
    }

    private Map<String, List<String>> loadCatalogGroupMemberships(final String groupResource,
                                                                  final String memberField) {
        final Map<String, List<String>> reverse = new LinkedHashMap<>();
        try {
            final List<String> rows = jdbc.queryForList(
                    "SELECT payload::text FROM der.metadata_catalog_item WHERE resource = ?",
                    String.class, groupResource);
            for (final String r : rows) {
                final JsonNode group = parseJson(r);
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
        } catch (final Exception ignored) {
            // empty in mock tests
        }
        return reverse;
    }

    private static JsonNode parseJson(final String s) {
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper().readTree(s);
        } catch (java.io.IOException ex) {
            throw new IllegalStateException("could not parse catalog payload", ex);
        }
    }

    /**
     * DHIS2 2.41–2.44 Gist API for core metadata collections
     * ({@code GET /api/{resource}/gist} and {@code GET /api/metadata/gist}).
     * Supports {@code fields}, {@code filter}, {@code rootJunction},
     * {@code order}, {@code page}, {@code pageSize}, and {@code total}.
     */
    @GetMapping({
            "/organisationUnits/gist", "/dataElements/gist", "/dataSets/gist",
            "/programs/gist", "/programStages/gist", "/trackedEntityAttributes/gist",
            "/trackedEntityTypes/gist", "/indicators/gist", "/indicatorGroups/gist",
            "/dataElementGroups/gist", "/organisationUnitGroups/gist",
            "/organisationUnitLevels/gist", "/optionSets/gist",
            "/userGroups/gist", "/userRoles/gist",
            "/categoryCombos/gist", "/categories/gist", "/categoryOptions/gist",
            "/legendSets/gist", "/validationRules/gist",
            "/dashboards/gist", "/visualizations/gist", "/maps/gist",
            "/eventVisualizations/gist", "/programIndicators/gist",
            "/attributes/gist", "/sqlViews/gist", "/options/gist", "/sections/gist"
    })
    public ResponseEntity<?> resourceGist(
            final Authentication auth,
            final HttpServletRequest request,
            @RequestParam(name = "fields", required = false) final String fields,
            @RequestParam(name = "filter", required = false) final List<String> filters,
            @RequestParam(name = "rootJunction", required = false) final String rootJunction,
            @RequestParam(name = "order", required = false) final List<String> order,
            @RequestParam(name = "paging", defaultValue = "true") final boolean paging,
            @RequestParam(name = "headless", defaultValue = "false") final boolean headless,
            @RequestParam(name = "page", defaultValue = "1") final int page,
            @RequestParam(name = "pageSize", defaultValue = "50") final int pageSize) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final String uri = request.getRequestURI();
        final String withoutGist = uri.substring(0, uri.lastIndexOf("/gist"));
        final String resource = withoutGist.substring(withoutGist.lastIndexOf('/') + 1);
        final List<JsonNode> raw = loadNodesForGist(resource);
        List<JsonNode> filtered = MetadataFilterEngine.filter(raw, filters, rootJunction, null);
        filtered = MetadataFilterEngine.sort(filtered, order);
        filtered = MetadataFilterEngine.postProcess(filtered, fields);
        if (headless) {
            return ResponseEntity.ok(filtered);
        }
        return ResponseEntity.ok(MetadataFilterEngine.paginate(
                resource, filtered, paging, page, pageSize));
    }

    @GetMapping("/{resource}/{uid}/{property}/gist")
    public ResponseEntity<?> subResourceGist(
            final Authentication auth,
            @PathVariable("resource") final String resource,
            @PathVariable("uid") final String uid,
            @PathVariable("property") final String property,
            @RequestParam(name = "fields", required = false) final String fields,
            @RequestParam(name = "filter", required = false) final List<String> filters,
            @RequestParam(name = "order", required = false) final List<String> order,
            @RequestParam(name = "paging", defaultValue = "true") final boolean paging,
            @RequestParam(name = "headless", defaultValue = "false") final boolean headless,
            @RequestParam(name = "page", defaultValue = "1") final int page,
            @RequestParam(name = "pageSize", defaultValue = "50") final int pageSize) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final List<JsonNode> items = new ArrayList<>();
        for (final JsonNode parent : loadNodesForGist(resource)) {
            if (uid.equals(parent.path("id").asText(""))) {
                final JsonNode prop = parent.get(property);
                if (prop != null && prop.isArray()) {
                    prop.forEach(items::add);
                }
                break;
            }
        }
        List<JsonNode> filtered = MetadataFilterEngine.filter(items, filters, "AND", null);
        filtered = MetadataFilterEngine.sort(filtered, order);
        filtered = MetadataFilterEngine.postProcess(filtered, fields);
        if (headless) {
            return ResponseEntity.ok(filtered);
        }
        return ResponseEntity.ok(MetadataFilterEngine.paginate(
                property, filtered, paging, page, pageSize));
    }

    @GetMapping("/metadata/gist")
    public ResponseEntity<Map<String, Object>> metadataGist(
            final Authentication auth,
            @RequestParam(name = "fields", required = false) final String fields,
            @RequestParam(name = "pageSize", defaultValue = "50") final int pageSize) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, Object> out = new LinkedHashMap<>();
        out.put("organisationUnits", MetadataFilterEngine.postProcess(
                loadNodesForGist("organisationUnits"), fields));
        out.put("dataElements", MetadataFilterEngine.postProcess(
                loadNodesForGist("dataElements"), fields));
        out.put("dataSets", MetadataFilterEngine.postProcess(
                loadNodesForGist("dataSets"), fields));
        out.put("programs", MetadataFilterEngine.postProcess(
                loadNodesForGist("programs"), fields));
        return ResponseEntity.ok(out);
    }

    private List<JsonNode> loadNodesForGist(final String resource) {
        return switch (resource) {
            case "organisationUnits" -> mirror.findAllOrganisationUnits().stream()
                    .map(MirroredEntity::payload).toList();
            case "dataElements" -> mirror.findAllDataElements().stream()
                    .map(MirroredEntity::payload).toList();
            case "dataSets" -> mirror.findAllDataSets().stream()
                    .map(MirroredEntity::payload).toList();
            case "programs" -> mirror.findAllPrograms().stream()
                    .map(MirroredEntity::payload).toList();
            case "trackedEntityTypes" -> mirror.findAllTrackedEntityTypes().stream()
                    .map(MirroredEntity::payload).toList();
            case "programStages" -> loadTablePayloads("der.metadata_program_stage");
            case "trackedEntityAttributes" -> loadTablePayloads("der.metadata_tracked_entity_attribute");
            default -> {
                final List<JsonNode> out = new ArrayList<>();
                try {
                    final List<String> rows = jdbc.queryForList(
                            "SELECT payload::text FROM der.metadata_catalog_item "
                                    + "WHERE resource = ? ORDER BY coalesce(display_name, dhis2_uid)",
                            String.class, resource);
                    for (final String r : rows) {
                        out.add(parseJson(r));
                    }
                } catch (final Exception ignored) {
                    // unseeded catalog
                }
                yield out;
            }
        };
    }

    private List<JsonNode> loadTablePayloads(final String table) {
        final List<JsonNode> out = new ArrayList<>();
        try {
            final List<String> rows = jdbc.queryForList(
                    "SELECT payload::text FROM " + table
                            + " ORDER BY coalesce(display_name, dhis2_uid)",
                    String.class);
            for (final String r : rows) {
                out.add(parseJson(r));
            }
        } catch (final Exception ignored) {
            // unseeded table in isolated unit tests
        }
        return out;
    }
}
