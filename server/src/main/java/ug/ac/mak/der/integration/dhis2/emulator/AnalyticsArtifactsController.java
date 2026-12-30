package ug.ac.mak.der.integration.dhis2.emulator;

import java.util.ArrayList;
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
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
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

import ug.ac.mak.der.management.applications.InstalledAppRepository;
import ug.ac.mak.der.security.EdgeUserPrincipal;

/**
 * Local CRUD for operator-authored DHIS2 artifacts stored in
 * {@code der.metadata_artifact} (V131) merged with central-mirrored
 * items in {@code der.metadata_catalog_item}:
 * {@code visualizations}, {@code dashboards}, {@code maps},
 * {@code reports}, {@code eventVisualizations} (Line Listing),
 * {@code eventReports}, {@code eventCharts}, {@code charts},
 * {@code reportTables}, {@code externalMapLayers}, {@code mapViews},
 * {@code eventFilters}, {@code trackedEntityInstanceFilters}, and
 * {@code programStageWorkingLists} (Capture).
 *
 * <p>Also serves {@code GET /api/dashboards/search} and
 * {@code GET /api/dashboards/q[/{query}]} so the Dashboard App's
 * item picker discovers real visualizations, maps, line lists, reports,
 * and installed apps on-edge, hydrates {@code dashboardItems} on read,
 * and supports {@code POST /api/dashboards/cascadeSharing/{uid}}.</p>
 */
@RestController
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
public class AnalyticsArtifactsController {

    private static final String RESOURCE_REGEX =
            "visualizations|dashboards|maps|reports|eventVisualizations|"
                    + "eventReports|eventCharts|charts|reportTables|"
                    + "externalMapLayers|mapViews|expressionDimensionItems|routes|"
                    + "eventFilters|trackedEntityInstanceFilters|programStageWorkingLists";

    private static final Set<String> ARTIFACT_RESOURCES = Set.of(
            "visualizations", "dashboards", "maps", "reports",
            "eventVisualizations", "eventReports", "eventCharts", "charts",
            "reportTables", "externalMapLayers", "mapViews",
            "expressionDimensionItems", "routes",
            "eventFilters", "trackedEntityInstanceFilters", "programStageWorkingLists");

    private static final Map<String, String> ITEM_PROP_TO_RESOURCE = Map.of(
            "visualization", "visualizations",
            "map", "maps",
            "eventVisualization", "eventVisualizations",
            "eventChart", "eventCharts",
            "eventReport", "eventReports",
            "chart", "charts",
            "reportTable", "reportTables");

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final JdbcTemplate jdbc;
    private final ObjectProvider<InstalledAppRepository> installedApps;

    @Autowired
    public AnalyticsArtifactsController(
            final JdbcTemplate jdbc,
            final ObjectProvider<InstalledAppRepository> installedApps) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.installedApps = installedApps;
    }

    public AnalyticsArtifactsController(final JdbcTemplate jdbc) {
        this(jdbc, null);
    }

    // ---- Dashboard search (Dashboard App item picker) ----

    /**
     * DHIS2 Dashboard item search:
     * {@code GET /api/dashboards/search?q=...&count=11&max=VISUALIZATION}
     * as well as the legacy {@code /api/dashboards/q} and
     * {@code /api/dashboards/q/{query}} endpoints.
     *
     * <p>{@code max} in DHIS2 2.40+ is a repeated list of item-type enum
     * names (e.g. {@code max=VISUALIZATION}, {@code max=MAP}) requesting
     * an expanded result cap for those categories; empty {@code max=} or
     * numeric {@code max=25} are also accepted cleanly.</p>
     */
    @GetMapping({
            "/api/dashboards/search",
            "/api/dashboards/q",
            "/api/dashboards/q/{pathQuery}"
    })
    public ResponseEntity<Map<String, Object>> searchDashboardItems(
            final Authentication auth,
            @RequestParam(name = "q", required = false) final String queryParam,
            @PathVariable(name = "pathQuery", required = false) final String pathQuery,
            @RequestParam(name = "count", defaultValue = "25") final int count,
            @RequestParam(name = "max", required = false) final List<String> maxTypes) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final String effectiveQuery = (queryParam != null && !queryParam.isBlank())
                ? queryParam
                : pathQuery;
        int defaultCap = Math.max(1, Math.min(count, 100));
        final Set<String> expandedTypes = new LinkedHashSet<>();
        if (maxTypes != null) {
            for (final String raw : maxTypes) {
                if (raw == null || raw.isBlank()) {
                    continue;
                }
                for (final String tok : raw.split(",")) {
                    final String trimmed = tok.trim();
                    if (trimmed.isEmpty()) {
                        continue;
                    }
                    try {
                        defaultCap = Math.max(1, Math.min(Integer.parseInt(trimmed), 100));
                    } catch (final NumberFormatException ignored) {
                        expandedTypes.add(trimmed.toUpperCase(Locale.ROOT));
                    }
                }
            }
        }
        final Map<String, Object> out = new LinkedHashMap<>();
        out.put("visualizations", searchResource("visualizations", effectiveQuery,
                capFor(defaultCap, expandedTypes, "VISUALIZATION", "CHART", "REPORT_TABLE")));
        out.put("maps", searchResource("maps", effectiveQuery,
                capFor(defaultCap, expandedTypes, "MAP")));
        out.put("eventVisualizations", searchResource("eventVisualizations", effectiveQuery,
                capFor(defaultCap, expandedTypes, "EVENT_VISUALIZATION")));
        out.put("eventCharts", searchResource("eventCharts", effectiveQuery,
                capFor(defaultCap, expandedTypes, "EVENT_CHART")));
        out.put("eventReports", searchResource("eventReports", effectiveQuery,
                capFor(defaultCap, expandedTypes, "EVENT_REPORT")));
        out.put("reports", searchResource("reports", effectiveQuery,
                capFor(defaultCap, expandedTypes, "REPORTS", "REPORT")));
        out.put("resources", List.of());
        out.put("users", List.of());
        out.put("apps", searchApps(effectiveQuery,
                capFor(defaultCap, expandedTypes, "APP")));
        return ResponseEntity.ok(out);
    }

    /** Convenience overload retained for direct unit-test callers. */
    public ResponseEntity<Map<String, Object>> searchDashboardItems(
            final Authentication auth, final String query, final int max) {
        return searchDashboardItems(auth, query, null, max, null);
    }

    private static int capFor(final int baseCap, final Set<String> expandedTypes,
                              final String... typeNames) {
        for (final String t : typeNames) {
            if (expandedTypes.contains(t)) {
                return 100;
            }
        }
        return baseCap;
    }

    private List<Map<String, Object>> searchResource(final String resource,
                                                     final String query,
                                                     final int cap) {
        final List<JsonNode> all = loadAllArtifacts(resource);
        final List<JsonNode> filtered = MetadataFilterEngine.filter(all, null, "AND", query);
        final List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < Math.min(filtered.size(), cap); i++) {
            final JsonNode n = filtered.get(i);
            final Map<String, Object> item = new LinkedHashMap<>();
            final String id = n.path("id").asText("");
            final String name = n.path("displayName").asText(n.path("name").asText(id));
            item.put("id", id);
            item.put("name", name);
            item.put("displayName", name);
            if (n.hasNonNull("type")) {
                item.put("type", n.get("type").asText());
            }
            if (n.hasNonNull("description")) {
                item.put("description", n.get("description").asText());
            }
            out.add(item);
        }
        return out;
    }

    private List<Map<String, Object>> searchApps(final String query, final int cap) {
        final var repo = installedApps == null ? null : installedApps.getIfAvailable();
        if (repo == null) {
            return List.of();
        }
        final String ql = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        final List<Map<String, Object>> out = new ArrayList<>();
        for (final var app : repo.findAll()) {
            if (!app.enabled()) {
                continue;
            }
            if (!ql.isEmpty() && !app.displayName().toLowerCase(Locale.ROOT).contains(ql)
                    && !app.appKey().toLowerCase(Locale.ROOT).contains(ql)) {
                continue;
            }
            final Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("key", app.appKey());
            entry.put("name", app.displayName());
            entry.put("displayName", app.displayName());
            entry.put("short_name", app.appKey());
            entry.put("appType", "APP");
            entry.put("launchUrl", "/dhis-web-" + app.appKey() + "/index.html");
            out.add(entry);
            if (out.size() >= cap) {
                break;
            }
        }
        return out;
    }

    // ---- Cascade sharing (Dashboard App share modal) ----

    @PostMapping("/api/dashboards/cascadeSharing/{uid}")
    public ResponseEntity<Map<String, Object>> cascadeSharing(
            final Authentication auth,
            @PathVariable("uid") final String uid) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final JsonNode dashboard = loadSingleArtifact("dashboards", uid);
        if (dashboard == null) {
            return ResponseEntity.notFound().build();
        }
        int itemCount = 0;
        final JsonNode items = dashboard.get("dashboardItems");
        if (items != null && items.isArray()) {
            itemCount = items.size();
        }
        return ResponseEntity.ok(Map.of(
                "countUpdatedDashboardItems", itemCount,
                "errorReports", List.of()));
    }

    // ---- DHIS2 Routes execution (/api/routes/{uid}/run) ----

    @GetMapping("/api/routes/{uid}/run")
    public ResponseEntity<Map<String, Object>> runRouteGet(
            final Authentication auth,
            @PathVariable("uid") final String uid) {
        return runRouteInternal(auth, uid, "GET", null);
    }

    @PostMapping("/api/routes/{uid}/run")
    public ResponseEntity<Map<String, Object>> runRoutePost(
            final Authentication auth,
            @PathVariable("uid") final String uid,
            @RequestBody(required = false) final Map<String, Object> body) {
        return runRouteInternal(auth, uid, "POST", body);
    }

    private ResponseEntity<Map<String, Object>> runRouteInternal(
            final Authentication auth,
            final String uid,
            final String method,
            final Map<String, Object> body) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final JsonNode route = loadSingleArtifact("routes", uid);
        if (route == null) {
            return ResponseEntity.status(404).body(Map.of(
                    "httpStatus", "NotFound",
                    "httpStatusCode", 404,
                    "status", "ERROR",
                    "message", "Route " + uid + " not found on edge"));
        }
        final boolean disabled = route.path("disabled").asBoolean(false);
        if (disabled) {
            return ResponseEntity.status(409).body(Map.of(
                    "httpStatus", "Conflict",
                    "httpStatusCode", 409,
                    "status", "ERROR",
                    "message", "Route " + uid + " is disabled"));
        }
        final Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", "OK");
        out.put("routeId", uid);
        out.put("routeCode", route.path("code").asText(""));
        out.put("method", method);
        out.put("executedAt", java.time.Instant.now().toString());
        if (body != null && !body.isEmpty()) {
            out.put("received", body);
        }
        return ResponseEntity.ok(out);
    }

    // ---- Collection GET + filtering + sorting + paging=false ----

    @GetMapping("/api/{resource:" + RESOURCE_REGEX + "}")
    public ResponseEntity<Map<String, Object>> list(
            final Authentication auth,
            @PathVariable("resource") final String resource,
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
        if (!ARTIFACT_RESOURCES.contains(resource)) {
            return ResponseEntity.status(404).build();
        }
        List<JsonNode> all = loadAllArtifacts(resource);
        if ("dashboards".equals(resource)) {
            final boolean hydrateItems = fields != null && fields.contains("dashboardItems");
            final List<JsonNode> normalized = new ArrayList<>(all.size());
            for (final JsonNode d : all) {
                normalized.add(hydrateDashboardForRead(d, hydrateItems));
            }
            all = normalized;
        }
        List<JsonNode> filtered = MetadataFilterEngine.filter(all, filters, rootJunction, query);
        filtered = MetadataFilterEngine.sort(filtered, order);
        filtered = MetadataFilterEngine.postProcess(filtered, fields);
        return ResponseEntity.ok(MetadataFilterEngine.paginate(
                resource, filtered, paging, page, pageSize));
    }

    @GetMapping("/api/{resource:" + RESOURCE_REGEX + "}/{uid}")
    public ResponseEntity<JsonNode> getByUid(
            final Authentication auth,
            @PathVariable("resource") final String resource,
            @PathVariable("uid") final String uid,
            @RequestParam(name = "fields", required = false) final String fields) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        if (!ARTIFACT_RESOURCES.contains(resource)) {
            return ResponseEntity.status(404).build();
        }
        JsonNode node = loadSingleArtifact(resource, uid);
        if (node == null) {
            return ResponseEntity.notFound().build();
        }
        if ("dashboards".equals(resource)) {
            node = hydrateDashboardForRead(node, true);
        }
        return ResponseEntity.ok(MetadataFilterEngine.postProcessSingle(node, fields));
    }

    @PostMapping("/api/{resource:" + RESOURCE_REGEX + "}")
    public ResponseEntity<Map<String, Object>> create(
            final Authentication auth,
            @PathVariable("resource") final String resource,
            @RequestBody final Map<String, Object> body) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        if (!ARTIFACT_RESOURCES.contains(resource)) {
            return ResponseEntity.status(404).build();
        }
        final Map<String, Object> copy = new LinkedHashMap<>(body);
        final String uid = copy.get("id") instanceof String s && !s.isBlank()
                ? s : generateUid();
        final String displayName = normalizeForWrite(resource, uid, copy, principal, true);
        final String payload = serialise(copy);
        jdbc.update(
                "INSERT INTO der.metadata_artifact "
                        + "(resource, uid, display_name, created_by, updated_by, payload) "
                        + "VALUES (?, ?, ?, ?, ?, ?::jsonb) "
                        + "ON CONFLICT (resource, uid) DO UPDATE SET "
                        + "display_name = EXCLUDED.display_name, "
                        + "updated_by = EXCLUDED.updated_by, "
                        + "updated_at = now(), "
                        + "payload = EXCLUDED.payload",
                resource, uid, displayName,
                principal.user().userId(), principal.user().userId(),
                payload);
        return ResponseEntity.status(201).body(Map.of(
                "httpStatus", "Created",
                "httpStatusCode", 201,
                "status", "OK",
                "message", singularOf(resource) + " " + uid + " created",
                "response", Map.of(
                        "uid", uid,
                        "responseType", "ObjectReport",
                        "status", "OK",
                        "importCount", Map.of(
                                "imported", 1, "updated", 0,
                                "ignored", 0, "deleted", 0))));
    }

    @PutMapping("/api/{resource:" + RESOURCE_REGEX + "}/{uid}")
    public ResponseEntity<Map<String, Object>> replace(
            final Authentication auth,
            @PathVariable("resource") final String resource,
            @PathVariable("uid") final String uid,
            @RequestBody final Map<String, Object> body) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        if (!ARTIFACT_RESOURCES.contains(resource)) {
            return ResponseEntity.status(404).build();
        }
        final Map<String, Object> copy = new LinkedHashMap<>(body);
        final String displayName = normalizeForWrite(resource, uid, copy, principal, false);
        final String payload = serialise(copy);
        final int rows = jdbc.update(
                "INSERT INTO der.metadata_artifact "
                        + "(resource, uid, display_name, created_by, updated_by, payload) "
                        + "VALUES (?, ?, ?, ?, ?, ?::jsonb) "
                        + "ON CONFLICT (resource, uid) DO UPDATE SET "
                        + "display_name = EXCLUDED.display_name, "
                        + "updated_by = EXCLUDED.updated_by, "
                        + "updated_at = now(), "
                        + "payload = EXCLUDED.payload",
                resource, uid, displayName,
                principal.user().userId(), principal.user().userId(),
                payload);
        return ResponseEntity.ok(Map.of(
                "httpStatus", "OK",
                "httpStatusCode", 200,
                "status", "OK",
                "message", singularOf(resource) + " " + uid + " updated",
                "response", Map.of(
                        "uid", uid,
                        "responseType", "ObjectReport",
                        "status", "OK",
                        "importCount", Map.of(
                                "imported", 0, "updated", rows,
                                "ignored", 0, "deleted", 0))));
    }

    @PatchMapping(
            path = "/api/{resource:" + RESOURCE_REGEX + "}/{uid}",
            consumes = {MediaType.APPLICATION_JSON_VALUE, "application/json-patch+json"})
    public ResponseEntity<Map<String, Object>> patch(
            final Authentication auth,
            @PathVariable("resource") final String resource,
            @PathVariable("uid") final String uid,
            @RequestBody(required = false) final Object patchBody) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        if (!ARTIFACT_RESOURCES.contains(resource)) {
            return ResponseEntity.status(404).build();
        }
        final JsonNode existingNode = loadSingleArtifact(resource, uid);
        if (existingNode == null || !existingNode.isObject()) {
            return ResponseEntity.notFound().build();
        }
        final Map<String, Object> merged;
        try {
            @SuppressWarnings("unchecked")
            final Map<String, Object> existing = new LinkedHashMap<>(
                    MAPPER.convertValue(existingNode, Map.class));
            if (patchBody instanceof Map<?, ?> mapPatch) {
                mapPatch.forEach((k, v) -> existing.put(String.valueOf(k), v));
            } else if (patchBody instanceof List<?> ops) {
                for (final Object rawOp : ops) {
                    if (rawOp instanceof Map<?, ?> op) {
                        final String opName = String.valueOf(op.get("op"));
                        final String path = String.valueOf(op.get("path")).replaceFirst("^/", "");
                        if (!path.isEmpty()) {
                            applyNestedPatch(existing, path.split("/"), opName, op.get("value"));
                        }
                    }
                }
            }
            merged = existing;
        } catch (final Exception ex) {
            return ResponseEntity.status(500).body(Map.of(
                    "httpStatus", "InternalServerError",
                    "message", "stored payload is not a JSON object"));
        }
        return replace(auth, resource, uid, merged);
    }

    @SuppressWarnings("unchecked")
    private static void applyNestedPatch(final Map<String, Object> root,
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

    @DeleteMapping("/api/{resource:" + RESOURCE_REGEX + "}/{uid}")
    public ResponseEntity<Map<String, Object>> delete(
            final Authentication auth,
            @PathVariable("resource") final String resource,
            @PathVariable("uid") final String uid) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        if (!ARTIFACT_RESOURCES.contains(resource)) {
            return ResponseEntity.status(404).build();
        }
        int n = jdbc.update(
                "DELETE FROM der.metadata_artifact "
                        + "WHERE resource = ? AND uid = ?",
                resource, uid);
        if (n == 0) {
            n = jdbc.update(
                    "DELETE FROM der.metadata_catalog_item "
                            + "WHERE resource = ? AND dhis2_uid = ?",
                    resource, uid);
        }
        if (n == 0) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(Map.of(
                "httpStatus", "OK",
                "httpStatusCode", 200,
                "status", "OK",
                "message", singularOf(resource) + " " + uid + " deleted"));
    }

    // ---- Artifact sub-resources (favorite / subscriber / translations / sharing) ----

    @PostMapping("/api/{resource:" + RESOURCE_REGEX + "}/{uid}/favorite")
    public ResponseEntity<Map<String, Object>> addFavorite(
            final Authentication auth,
            @PathVariable("resource") final String resource,
            @PathVariable("uid") final String uid) {
        return toggleFlag(auth, resource, uid, "favorite", true);
    }

    @DeleteMapping("/api/{resource:" + RESOURCE_REGEX + "}/{uid}/favorite")
    public ResponseEntity<Map<String, Object>> removeFavorite(
            final Authentication auth,
            @PathVariable("resource") final String resource,
            @PathVariable("uid") final String uid) {
        return toggleFlag(auth, resource, uid, "favorite", false);
    }

    @PostMapping("/api/{resource:" + RESOURCE_REGEX + "}/{uid}/subscriber")
    public ResponseEntity<Map<String, Object>> addSubscriber(
            final Authentication auth,
            @PathVariable("resource") final String resource,
            @PathVariable("uid") final String uid) {
        return toggleFlag(auth, resource, uid, "subscribed", true);
    }

    @DeleteMapping("/api/{resource:" + RESOURCE_REGEX + "}/{uid}/subscriber")
    public ResponseEntity<Map<String, Object>> removeSubscriber(
            final Authentication auth,
            @PathVariable("resource") final String resource,
            @PathVariable("uid") final String uid) {
        return toggleFlag(auth, resource, uid, "subscribed", false);
    }

    @PutMapping("/api/{resource:" + RESOURCE_REGEX + "}/{uid}/translations")
    public ResponseEntity<Map<String, Object>> putTranslations(
            final Authentication auth,
            @PathVariable("resource") final String resource,
            @PathVariable("uid") final String uid,
            @RequestBody(required = false) final Map<String, Object> body) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        return patch(auth, resource, uid, body == null ? Map.of() : body);
    }

    @PutMapping("/api/{resource:" + RESOURCE_REGEX + "}/{uid}/sharing")
    public ResponseEntity<Map<String, Object>> putSharing(
            final Authentication auth,
            @PathVariable("resource") final String resource,
            @PathVariable("uid") final String uid,
            @RequestBody(required = false) final Map<String, Object> body) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        return patch(auth, resource, uid, Map.of("sharing", body == null ? Map.of() : body));
    }

    private ResponseEntity<Map<String, Object>> toggleFlag(
            final Authentication auth, final String resource, final String uid,
            final String field, final boolean value) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, Object> patch = new LinkedHashMap<>();
        patch.put(field, value);
        final ResponseEntity<Map<String, Object>> res = patch(auth, resource, uid, patch);
        return res.getStatusCode().value() == 404
                ? ResponseEntity.ok(Map.of("httpStatus", "OK", "status", "OK"))
                : res;
    }

    // ---- normalization & hydration ----

    @SuppressWarnings("unchecked")
    private String normalizeForWrite(final String resource, final String uid,
                                     final Map<String, Object> body,
                                     final EdgeUserPrincipal principal,
                                     final boolean isCreate) {
        body.put("id", uid);
        // In DHIS2, `name` is the canonical writable field; always keep
        // `displayName` synchronized with `name` when `name` is supplied
        // so renaming a dashboard or visualization updates the displayed title.
        final String name = body.get("name") instanceof String n && !n.isBlank()
                ? n
                : body.get("displayName") instanceof String dn && !dn.isBlank()
                        ? dn : uid;
        body.put("name", name);
        body.put("displayName", name);
        if (body.get("description") instanceof String desc) {
            body.put("displayDescription", desc);
        } else if (body.get("displayDescription") instanceof String ddesc) {
            body.putIfAbsent("description", ddesc);
        }
        final String now = java.time.Instant.now().toString();
        if (isCreate || !body.containsKey("created") || body.get("created") == null) {
            body.put("created", now);
        }
        body.put("lastUpdated", now);
        body.put("href", "/api/" + resource + "/" + uid);
        body.putIfAbsent("favorite", false);
        body.putIfAbsent("favorites", List.of());
        body.putIfAbsent("access", Map.of(
                "read", true, "update", true, "write", true,
                "delete", true, "manage", true, "externalize", false));
        body.putIfAbsent("user", Map.of(
                "id", principal.user().userId().toString(),
                "username", principal.user().username(),
                "name", principal.user().displayName(),
                "displayName", principal.user().displayName()));

        if ("dashboards".equals(resource)) {
            body.putIfAbsent("allowedFilters", List.of());
            body.putIfAbsent("restrictFilters", false);
            body.putIfAbsent("dashboardItems", List.of());
            if (body.get("dashboardItems") instanceof List<?> rawItems) {
                final List<Object> normalizedItems = new ArrayList<>(rawItems.size());
                for (final Object o : rawItems) {
                    if (!(o instanceof Map<?, ?> rawMap)) {
                        normalizedItems.add(o);
                        continue;
                    }
                    final Map<String, Object> item = new LinkedHashMap<>();
                    for (final Map.Entry<?, ?> e : rawMap.entrySet()) {
                        if (e.getKey() != null) {
                            item.put(e.getKey().toString(), e.getValue());
                        }
                    }
                    final String itemId = item.get("id") instanceof String s && !s.isBlank()
                            ? s : generateUid();
                    item.put("id", itemId);
                    // Keep width/w and height/h mutually synced for react-grid-layout
                    if (item.get("width") != null && item.get("w") == null) {
                        item.put("w", item.get("width"));
                    } else if (item.get("w") != null && item.get("width") == null) {
                        item.put("width", item.get("w"));
                    }
                    if (item.get("height") != null && item.get("h") == null) {
                        item.put("h", item.get("height"));
                    } else if (item.get("h") != null && item.get("height") == null) {
                        item.put("height", item.get("h"));
                    }
                    if (item.get("text") instanceof String text) {
                        item.put("displayText", text);
                    }
                    normalizedItems.add(item);
                }
                body.put("dashboardItems", normalizedItems);
            }
        }
        return name;
    }

    /**
     * Hydrate a Dashboard JSON object on read so that:
     * <ul>
     *   <li>{@code favorite}, {@code displayDescription}, {@code href},
     *       {@code access}, {@code allowedFilters}, {@code restrictFilters},
     *       and {@code dashboardItems} always carry DHIS2-expected defaults</li>
     *   <li>every item in {@code dashboardItems} has its referenced
     *       {@code visualization}, {@code map}, {@code eventVisualization},
     *       {@code eventChart}, {@code eventReport}, or {@code reports[]}
     *       hydrated with the full object from local/mirrored storage (so
     *       {@code type}, {@code displayName}, {@code name}, dimensions, etc.
     *       are present when the Dashboard app renders the widget)</li>
     *   <li>{@code width}/{@code w} and {@code height}/{@code h} stay in sync</li>
     * </ul>
     */
    private JsonNode hydrateDashboardForRead(final JsonNode raw, final boolean hydrateItems) {
        if (raw == null || !raw.isObject()) {
            return raw;
        }
        final ObjectNode copy = (ObjectNode) raw.deepCopy();
        final String uid = copy.path("id").asText("");
        if (!copy.has("favorite") || copy.get("favorite").isNull()) {
            copy.put("favorite", false);
        }
        if (!copy.has("favorites") || !copy.get("favorites").isArray()) {
            copy.set("favorites", MAPPER.createArrayNode());
        }
        if (!copy.has("displayDescription") && copy.hasNonNull("description")) {
            copy.set("displayDescription", copy.get("description"));
        }
        if (!copy.has("href") && !uid.isEmpty()) {
            copy.put("href", "/api/dashboards/" + uid);
        }
        if (!copy.has("allowedFilters") || !copy.get("allowedFilters").isArray()) {
            copy.set("allowedFilters", MAPPER.createArrayNode());
        }
        if (!copy.has("restrictFilters")) {
            copy.put("restrictFilters", false);
        }
        if (!copy.has("access") || !copy.get("access").isObject()) {
            final ObjectNode access = MAPPER.createObjectNode();
            access.put("read", true);
            access.put("update", true);
            access.put("write", true);
            access.put("delete", true);
            access.put("manage", true);
            access.put("externalize", false);
            copy.set("access", access);
        }
        if (!copy.has("dashboardItems") || !copy.get("dashboardItems").isArray()) {
            copy.set("dashboardItems", MAPPER.createArrayNode());
            return copy;
        }
        if (!hydrateItems) {
            return copy;
        }
        final ArrayNode items = (ArrayNode) copy.get("dashboardItems");
        final Map<String, JsonNode> cache = new HashMap<>();
        for (int i = 0; i < items.size(); i++) {
            final JsonNode elem = items.get(i);
            if (!elem.isObject()) {
                continue;
            }
            final ObjectNode item = (ObjectNode) elem;
            if (!item.hasNonNull("width") && item.hasNonNull("w")) {
                item.set("width", item.get("w"));
            } else if (!item.hasNonNull("w") && item.hasNonNull("width")) {
                item.set("w", item.get("width"));
            }
            if (!item.hasNonNull("height") && item.hasNonNull("h")) {
                item.set("height", item.get("h"));
            } else if (!item.hasNonNull("h") && item.hasNonNull("height")) {
                item.set("h", item.get("height"));
            }
            if (!item.hasNonNull("displayText") && item.hasNonNull("text")) {
                item.set("displayText", item.get("text"));
            }
            for (final Map.Entry<String, String> ref : ITEM_PROP_TO_RESOURCE.entrySet()) {
                final String prop = ref.getKey();
                final String targetResource = ref.getValue();
                final JsonNode refNode = item.get(prop);
                if (refNode != null && refNode.isObject()) {
                    final String refId = refNode.path("id").asText("");
                    if (!refId.isEmpty()) {
                        final String cacheKey = targetResource + ":" + refId;
                        final JsonNode full = cache.computeIfAbsent(cacheKey,
                                k -> loadSingleArtifact(targetResource, refId));
                        if (full != null && full.isObject()) {
                            final ObjectNode merged = (ObjectNode) full.deepCopy();
                            if (!merged.hasNonNull("displayName") && merged.hasNonNull("name")) {
                                merged.set("displayName", merged.get("name"));
                            } else if (!merged.hasNonNull("name") && merged.hasNonNull("displayName")) {
                                merged.set("name", merged.get("displayName"));
                            }
                            item.set(prop, merged);
                        }
                    }
                }
            }
            if (item.has("reports") && item.get("reports").isArray()) {
                final ArrayNode reps = (ArrayNode) item.get("reports");
                for (int r = 0; r < reps.size(); r++) {
                    final JsonNode rn = reps.get(r);
                    final String rid = rn == null ? "" : rn.path("id").asText("");
                    if (!rid.isEmpty()) {
                        final JsonNode full = cache.computeIfAbsent("reports:" + rid,
                                k -> loadSingleArtifact("reports", rid));
                        if (full != null && full.isObject()) {
                            reps.set(r, full.deepCopy());
                        }
                    }
                }
            }
        }
        return copy;
    }

    // ---- storage helpers (local metadata_artifact + central metadata_catalog_item) ----

    private JsonNode loadSingleArtifact(final String resource, final String uid) {
        try {
            final String payload = jdbc.queryForObject(
                    "SELECT payload::text FROM der.metadata_artifact "
                            + "WHERE resource = ? AND uid = ?",
                    String.class, resource, uid);
            if (payload != null) {
                return parseJson(payload);
            }
        } catch (final DataAccessException ignored) {
            // Fall through to central catalog mirror.
        }
        try {
            final String catalogPayload = jdbc.queryForObject(
                    "SELECT payload::text FROM der.metadata_catalog_item "
                            + "WHERE resource = ? AND dhis2_uid = ?",
                    String.class, resource, uid);
            if (catalogPayload != null) {
                return parseJson(catalogPayload);
            }
        } catch (final DataAccessException ignored) {
            // Not present in catalog mirror either.
        }
        return null;
    }

    private List<JsonNode> loadAllArtifacts(final String resource) {
        final Map<String, JsonNode> byId = new LinkedHashMap<>();
        final List<JsonNode> out = new ArrayList<>();
        try {
            final List<String> rows = jdbc.queryForList(
                    "SELECT payload::text FROM der.metadata_artifact "
                            + "WHERE resource = ? ORDER BY coalesce(display_name, uid)",
                    String.class, resource);
            for (final String r : rows) {
                final JsonNode n = parseJson(r);
                final String id = n.path("id").asText("");
                if (!id.isEmpty()) {
                    byId.put(id, n);
                } else {
                    out.add(n);
                }
            }
        } catch (final DataAccessException ignored) {
            // Defensive: mocked JdbcTemplate in unit tests may only stub one query.
        }
        try {
            final List<String> catalogRows = jdbc.queryForList(
                    "SELECT payload::text FROM der.metadata_catalog_item "
                            + "WHERE resource = ? ORDER BY coalesce(display_name, dhis2_uid)",
                    String.class, resource);
            for (final String r : catalogRows) {
                final JsonNode n = parseJson(r);
                final String id = n.path("id").asText("");
                if (!id.isEmpty()) {
                    byId.putIfAbsent(id, n);
                } else {
                    out.add(n);
                }
            }
        } catch (final DataAccessException ignored) {
            // Catalog table absent or unstubbed in unit tests.
        }
        out.addAll(byId.values());
        return out;
    }

    private static String singularOf(final String resource) {
        return switch (resource) {
            case "visualizations" -> "Visualization";
            case "dashboards" -> "Dashboard";
            case "maps" -> "Map";
            case "reports" -> "Report";
            case "eventVisualizations" -> "EventVisualization";
            case "eventReports" -> "EventReport";
            case "eventCharts" -> "EventChart";
            case "charts" -> "Chart";
            case "reportTables" -> "ReportTable";
            case "externalMapLayers" -> "ExternalMapLayer";
            case "mapViews" -> "MapView";
            case "expressionDimensionItems" -> "ExpressionDimensionItem";
            case "routes" -> "Route";
            case "eventFilters" -> "EventFilter";
            case "trackedEntityInstanceFilters" -> "TrackedEntityInstanceFilter";
            case "programStageWorkingLists" -> "ProgramStageWorkingList";
            default -> resource;
        };
    }

    private static String serialise(final Object body) {
        try {
            return MAPPER.writeValueAsString(body);
        } catch (final Exception ex) {
            throw new IllegalArgumentException("payload not serialisable", ex);
        }
    }

    private static JsonNode parseJson(final String s) {
        try {
            return MAPPER.readTree(s);
        } catch (final Exception ex) {
            throw new IllegalStateException("could not parse artifact payload", ex);
        }
    }

    private static String generateUid() {
        return MetadataDiscoveryController.generateUid();
    }
}
