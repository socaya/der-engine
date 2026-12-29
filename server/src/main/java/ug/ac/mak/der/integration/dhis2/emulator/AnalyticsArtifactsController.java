package ug.ac.mak.der.integration.dhis2.emulator;

import java.util.ArrayList;
import java.util.LinkedHashMap;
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
 * {@code der.metadata_artifact} (V131):
 * {@code visualizations}, {@code dashboards}, {@code maps},
 * {@code reports}, {@code eventVisualizations} (Line Listing),
 * {@code eventReports}, {@code eventCharts}, {@code charts},
 * {@code reportTables}, {@code externalMapLayers}, {@code mapViews},
 * {@code eventFilters}, {@code trackedEntityInstanceFilters}, and
 * {@code programStageWorkingLists} (Capture).
 *
 * <p>Also serves {@code GET /api/dashboards/search} so the Dashboard App's
 * item picker discovers real visualizations, maps, line lists, reports,
 * and installed apps on-edge.</p>
 */
@RestController
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
public class AnalyticsArtifactsController {

    private static final String RESOURCE_REGEX =
            "visualizations|dashboards|maps|reports|eventVisualizations|"
                    + "eventReports|eventCharts|charts|reportTables|"
                    + "externalMapLayers|mapViews|"
                    + "eventFilters|trackedEntityInstanceFilters|programStageWorkingLists";

    private static final Set<String> ARTIFACT_RESOURCES = Set.of(
            "visualizations", "dashboards", "maps", "reports",
            "eventVisualizations", "eventReports", "eventCharts", "charts",
            "reportTables", "externalMapLayers", "mapViews",
            "eventFilters", "trackedEntityInstanceFilters", "programStageWorkingLists");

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

    @GetMapping("/api/dashboards/search")
    public ResponseEntity<Map<String, Object>> searchDashboardItems(
            final Authentication auth,
            @RequestParam(name = "q", required = false) final String query,
            @RequestParam(name = "max", defaultValue = "25") final int max) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final int cap = Math.max(1, Math.min(max, 100));
        final Map<String, Object> out = new LinkedHashMap<>();
        out.put("visualizations", searchResource("visualizations", query, cap));
        out.put("maps", searchResource("maps", query, cap));
        out.put("eventVisualizations", searchResource("eventVisualizations", query, cap));
        out.put("eventCharts", searchResource("eventCharts", query, cap));
        out.put("eventReports", searchResource("eventReports", query, cap));
        out.put("reports", searchResource("reports", query, cap));
        out.put("resources", List.of());
        out.put("users", List.of());
        out.put("apps", searchApps(query, cap));
        return ResponseEntity.ok(out);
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
            if (n.has("type")) {
                item.put("type", n.get("type").asText());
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
            out.add(Map.of(
                    "key", app.appKey(),
                    "name", app.displayName(),
                    "appType", "APP",
                    "launchUrl", "/dhis-web-" + app.appKey() + "/index.html"));
            if (out.size() >= cap) {
                break;
            }
        }
        return out;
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
        final List<JsonNode> all = loadAllArtifacts(resource);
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
        try {
            final String payload = jdbc.queryForObject(
                    "SELECT payload::text FROM der.metadata_artifact "
                            + "WHERE resource = ? AND uid = ?",
                    String.class, resource, uid);
            if (payload == null) {
                return ResponseEntity.notFound().build();
            }
            return ResponseEntity.ok(MetadataFilterEngine.postProcessSingle(parseJson(payload), fields));
        } catch (final org.springframework.dao.EmptyResultDataAccessException ex) {
            return ResponseEntity.notFound().build();
        }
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
        final String uid = body.get("id") instanceof String s && !s.isBlank()
                ? s : generateUid();
        body.put("id", uid);
        final String displayName = body.get("displayName") instanceof String n ? n
                : body.get("name") instanceof String n2 ? n2 : uid;
        body.putIfAbsent("displayName", displayName);
        body.putIfAbsent("name", displayName);
        final String now = java.time.Instant.now().toString();
        body.putIfAbsent("created", now);
        body.put("lastUpdated", now);
        body.putIfAbsent("access", Map.of(
                "read", true, "update", true, "write", true,
                "delete", true, "manage", true, "externalize", false));
        final String payload = serialise(body);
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
        body.put("id", uid);
        final String displayName = body.get("displayName") instanceof String n ? n
                : body.get("name") instanceof String n2 ? n2 : uid;
        body.putIfAbsent("displayName", displayName);
        body.put("lastUpdated", java.time.Instant.now().toString());
        body.putIfAbsent("access", Map.of(
                "read", true, "update", true, "write", true,
                "delete", true, "manage", true, "externalize", false));
        final String payload = serialise(body);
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

    @PatchMapping("/api/{resource:" + RESOURCE_REGEX + "}/{uid}")
    public ResponseEntity<Map<String, Object>> patch(
            final Authentication auth,
            @PathVariable("resource") final String resource,
            @PathVariable("uid") final String uid,
            @RequestBody final Map<String, Object> body) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        if (!ARTIFACT_RESOURCES.contains(resource)) {
            return ResponseEntity.status(404).build();
        }
        final String current;
        try {
            current = jdbc.queryForObject(
                    "SELECT payload::text FROM der.metadata_artifact "
                            + "WHERE resource = ? AND uid = ?",
                    String.class, resource, uid);
        } catch (final org.springframework.dao.EmptyResultDataAccessException ex) {
            return ResponseEntity.notFound().build();
        }
        if (current == null) {
            return ResponseEntity.notFound().build();
        }
        final Map<String, Object> merged;
        try {
            @SuppressWarnings("unchecked")
            final Map<String, Object> existing = MAPPER.readValue(current, Map.class);
            existing.putAll(body);
            merged = existing;
        } catch (final Exception ex) {
            return ResponseEntity.status(500).body(Map.of(
                    "httpStatus", "InternalServerError",
                    "message", "stored payload is not a JSON object"));
        }
        return replace(auth, resource, uid, merged);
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
        final int n = jdbc.update(
                "DELETE FROM der.metadata_artifact "
                        + "WHERE resource = ? AND uid = ?",
                resource, uid);
        if (n == 0) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(Map.of(
                "httpStatus", "OK",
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

    // ---- helpers ----

    private List<JsonNode> loadAllArtifacts(final String resource) {
        final List<String> rows = jdbc.queryForList(
                "SELECT payload::text FROM der.metadata_artifact "
                        + "WHERE resource = ? ORDER BY coalesce(display_name, uid)",
                String.class, resource);
        final List<JsonNode> out = new ArrayList<>(rows.size());
        for (final String r : rows) {
            out.add(parseJson(r));
        }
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
