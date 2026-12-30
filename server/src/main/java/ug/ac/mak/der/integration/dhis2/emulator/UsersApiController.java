package ug.ac.mak.der.integration.dhis2.emulator;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ug.ac.mak.der.security.EdgeUserPrincipal;

/**
 * Official DHIS2 User App, User Profile App, Capture assignee/sharing search,
 * and Messaging recipient lookup endpoints:
 *
 * <ul>
 *   <li>{@code GET /api/users}, {@code GET /api/users/{uid}}, {@code GET /api/users/gist}, {@code GET /api/userLookup}</li>
 *   <li>{@code GET /api/authorities}</li>
 *   <li>{@code GET/POST/DELETE /api/apiToken} (Personal Access Tokens in User Profile App)</li>
 * </ul>
 */
@RestController
@RequestMapping(path = "/api", produces = MediaType.APPLICATION_JSON_VALUE)
public class UsersApiController {

    private static final String PAT_NS = "pat:";
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final SecureRandom RNG = new SecureRandom();

    private static final List<String> SYSTEM_AUTHORITIES = List.of(
            "ALL",
            "F_DATAVALUE_ADD", "F_DATAVALUE_DELETE",
            "F_TRACKED_ENTITY_ADD", "F_TRACKED_ENTITY_UPDATE", "F_TRACKED_ENTITY_DELETE",
            "F_TRACKED_ENTITY_INSTANCE_SEARCH", "F_TRACKED_ENTITY_INSTANCE_SEARCH_IN_ALL_ORGUNITS",
            "F_TRACKED_ENTITY_DATAVALUE_ADD", "F_TRACKED_ENTITY_DATAVALUE_DELETE",
            "F_PROGRAM_ENROLLMENT", "F_PROGRAM_UNENROLLMENT", "F_ENROLLMENT_CASCADE_DELETE",
            "F_VIEW_EVENT_ANALYTICS", "F_VIEW_UNAPPROVED_DATA",
            "F_APPROVE_DATA", "F_APPROVE_DATA_LOWER_LEVELS", "F_ACCEPT_DATA_LOWER_LEVELS",
            "F_VISUALIZATION_PUBLIC_ADD", "F_DASHBOARD_PUBLIC_ADD", "F_MAP_PUBLIC_ADD",
            "F_EVENT_VISUALIZATION_PUBLIC_ADD", "F_REPORT_PUBLIC_ADD", "F_INTERPRETATION_ADD",
            "F_USER_VIEW", "F_USER_ADD", "F_USERROLE_PUBLIC_ADD", "F_USERGROUP_PUBLIC_ADD",
            "F_DATASTORE_ADD", "F_PERFORM_MAINTENANCE", "F_SYSTEM_SETTING",
            "M_dhis-web-capture", "M_dhis-web-aggregate-data-entry", "M_dhis-web-dashboard",
            "M_dhis-web-data-visualizer", "M_dhis-web-maps", "M_dhis-web-line-listing",
            "M_dhis-web-reports", "M_dhis-web-data-quality", "M_dhis-web-data-administration",
            "M_dhis-web-maintenance", "M_dhis-web-settings", "M_dhis-web-user",
            "M_dhis-web-user-profile", "M_dhis-web-import-export", "M_dhis-web-datastore",
            "M_dhis-web-scheduler", "M_dhis-web-messaging", "M_dhis-web-app-management",
            "M_dhis-web-sms-configuration", "M_dhis-web-translations", "M_dhis-web-usage-analytics");

    private final JdbcTemplate jdbc;
    private final UserSettingsRepository userSettings;

    public UsersApiController(final JdbcTemplate jdbc,
                              final UserSettingsRepository userSettings) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.userSettings = Objects.requireNonNull(userSettings, "userSettings");
    }

    @GetMapping({"/users", "/users/gist"})
    public ResponseEntity<Map<String, Object>> listUsers(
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
        final List<JsonNode> all = loadUsers();
        List<JsonNode> filtered = MetadataFilterEngine.filter(all, filters, rootJunction, query);
        filtered = MetadataFilterEngine.sort(filtered, order);
        filtered = MetadataFilterEngine.postProcess(filtered, fields);
        return ResponseEntity.ok(MetadataFilterEngine.paginate(
                "users", filtered, paging, page, pageSize));
    }

    @GetMapping("/users/{uid}")
    public ResponseEntity<?> userByUid(final Authentication auth,
                                       @PathVariable("uid") final String uid,
                                       @RequestParam(name = "fields", required = false)
                                           final String fields) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        for (final JsonNode u : loadUsers()) {
            if (uid.equals(u.path("id").asText("")) || uid.equals(u.path("username").asText(""))) {
                return ResponseEntity.ok(MetadataFilterEngine.postProcessSingle(u, fields));
            }
        }
        return ResponseEntity.status(404).body(Map.of(
                "httpStatus", "NotFound", "httpStatusCode", 404,
                "status", "ERROR", "message", "User " + uid + " not found"));
    }

    @GetMapping("/userLookup")
    public ResponseEntity<Map<String, Object>> userLookup(
            final Authentication auth,
            @RequestParam(name = "query", required = false) final String query) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final String ql = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        final List<Map<String, Object>> out = new ArrayList<>();
        for (final JsonNode u : loadUsers()) {
            final String uname = u.path("username").asText("");
            final String dname = u.path("displayName").asText("");
            if (!ql.isEmpty() && !uname.toLowerCase(Locale.ROOT).contains(ql)
                    && !dname.toLowerCase(Locale.ROOT).contains(ql)) {
                continue;
            }
            out.add(Map.of(
                    "id", u.path("id").asText(""),
                    "username", uname,
                    "firstName", u.path("firstName").asText(dname),
                    "surname", u.path("surname").asText(""),
                    "displayName", dname));
        }
        return ResponseEntity.ok(Map.of("users", out));
    }

    @GetMapping("/userLookup/{uid}")
    public ResponseEntity<?> userLookupByUid(
            final Authentication auth,
            @PathVariable("uid") final String uid) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        for (final JsonNode u : loadUsers()) {
            if (uid.equals(u.path("id").asText("")) || uid.equals(u.path("username").asText(""))) {
                final String uname = u.path("username").asText("");
                final String dname = u.path("displayName").asText(uname);
                return ResponseEntity.ok(Map.of(
                        "id", u.path("id").asText(""),
                        "username", uname,
                        "firstName", u.path("firstName").asText(dname),
                        "surname", u.path("surname").asText(""),
                        "displayName", dname));
            }
        }
        return ResponseEntity.status(404).body(Map.of(
                "httpStatus", "NotFound", "httpStatusCode", 404,
                "status", "ERROR", "message", "User " + uid + " not found"));
    }

    @PostMapping(path = "/users", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> createUser(
            final Authentication auth,
            @RequestBody final Map<String, Object> body) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        if (!isAdmin(principal)) {
            return ResponseEntity.status(403).body(Map.of(
                    "httpStatus", "Forbidden", "httpStatusCode", 403,
                    "status", "ERROR", "message", "ADMIN role required to create users"));
        }
        final String username = extractUsername(body);
        if (username == null || username.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "httpStatus", "BadRequest", "httpStatusCode", 400,
                    "status", "ERROR", "message", "username is required"));
        }
        final String dhis2Uid = body.get("id") instanceof String s && !s.isBlank()
                ? s : MetadataDiscoveryController.generateUid();
        final String displayName = extractDisplayName(body, username);
        final boolean enabled = !Boolean.TRUE.equals(body.get("disabled"));
        final java.util.UUID userId = java.util.UUID.randomUUID();
        final String rawPassword = extractPassword(body);
        final String passwordHash = rawPassword != null && !rawPassword.isBlank() && passwordHasher != null
                ? passwordHasher.hash(rawPassword)
                : "{noop}edge-managed-" + userId;
        try {
            jdbc.update(
                    "INSERT INTO der.edge_user (user_id, username, display_name, password_hash, "
                            + "dhis2_user_uid, enabled, origin) "
                            + "VALUES (?, ?, ?, ?, ?, ?, 'EDGE_LOCAL')",
                    userId, username, displayName, passwordHash, dhis2Uid, enabled);
            persistUserAttributes(userId, body);
        } catch (final org.springframework.dao.DataAccessException ex) {
            return ResponseEntity.status(409).body(Map.of(
                    "httpStatus", "Conflict", "httpStatusCode", 409,
                    "status", "ERROR", "message", "Could not create user: " + ex.getMostSpecificCause().getMessage()));
        }
        return ResponseEntity.status(201).body(Map.of(
                "httpStatus", "Created", "httpStatusCode", 201, "status", "OK",
                "message", "User " + dhis2Uid + " created",
                "response", Map.of("uid", dhis2Uid, "responseType", "ObjectReport", "status", "OK")));
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private ug.ac.mak.der.security.PasswordHasher passwordHasher;

    @org.springframework.web.bind.annotation.PutMapping(
            path = "/users/{uid}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> updateUser(
            final Authentication auth,
            @PathVariable("uid") final String uid,
            @RequestBody final Map<String, Object> body) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        if (!isAdmin(principal)) {
            return ResponseEntity.status(403).body(Map.of(
                    "httpStatus", "Forbidden", "httpStatusCode", 403,
                    "status", "ERROR", "message", "ADMIN role required to update users"));
        }
        final String displayName = extractDisplayName(body, uid);
        final boolean enabled = !Boolean.TRUE.equals(body.get("disabled"));
        final int updated = jdbc.update(
                "UPDATE der.edge_user SET display_name = ?, enabled = ?, updated_at = now() "
                        + "WHERE dhis2_user_uid = ? OR user_id::text = ? OR username = ?",
                displayName, enabled, uid, uid, uid);
        if (updated == 0) {
            return ResponseEntity.status(404).body(Map.of(
                    "httpStatus", "NotFound", "httpStatusCode", 404,
                    "status", "ERROR", "message", "User " + uid + " not found"));
        }
        final java.util.UUID resolvedId = resolveUserUuid(uid);
        if (resolvedId != null) {
            final String rawPassword = extractPassword(body);
            if (rawPassword != null && !rawPassword.isBlank() && passwordHasher != null) {
                jdbc.update("UPDATE der.edge_user SET password_hash = ?, updated_at = now() WHERE user_id = ?",
                        passwordHasher.hash(rawPassword), resolvedId);
            }
            persistUserAttributes(resolvedId, body);
        }
        return ResponseEntity.ok(Map.of(
                "httpStatus", "OK", "httpStatusCode", 200, "status", "OK",
                "message", "User " + uid + " updated",
                "response", Map.of("uid", uid, "responseType", "ObjectReport", "status", "OK")));
    }

    @org.springframework.web.bind.annotation.PatchMapping(
            path = "/users/{uid}",
            consumes = {MediaType.APPLICATION_JSON_VALUE, "application/json-patch+json"})
    public ResponseEntity<Map<String, Object>> patchUser(
            final Authentication auth,
            @PathVariable("uid") final String uid,
            @RequestBody(required = false) final Object patchBody) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        if (!isAdmin(principal)) {
            return ResponseEntity.status(403).body(Map.of(
                    "httpStatus", "Forbidden", "httpStatusCode", 403,
                    "status", "ERROR", "message", "ADMIN role required to update users"));
        }
        final java.util.UUID resolvedId = resolveUserUuid(uid);
        if (resolvedId == null) {
            return ResponseEntity.status(404).body(Map.of(
                    "httpStatus", "NotFound", "httpStatusCode", 404,
                    "status", "ERROR", "message", "User " + uid + " not found"));
        }
        final Map<String, Object> flat = new LinkedHashMap<>();
        if (patchBody instanceof Map<?, ?> m) {
            m.forEach((k, v) -> flat.put(String.valueOf(k), v));
        } else if (patchBody instanceof List<?> ops) {
            for (final Object o : ops) {
                if (o instanceof Map<?, ?> op) {
                    final String path = String.valueOf(op.get("path")).replaceFirst("^/", "");
                    if (!path.isEmpty()) {
                        flat.put(path, op.get("value"));
                    }
                }
            }
        }
        final Object disabledVal = flat.containsKey("disabled")
                ? flat.get("disabled") : flat.get("userCredentials/disabled");
        if (disabledVal != null) {
            final boolean enabled = !Boolean.TRUE.equals(disabledVal)
                    && !"true".equalsIgnoreCase(String.valueOf(disabledVal));
            jdbc.update(
                    "UPDATE der.edge_user SET enabled = ?, updated_at = now() WHERE user_id = ?",
                    enabled, resolvedId);
        }
        if (flat.containsKey("firstName") || flat.containsKey("surname") || flat.containsKey("displayName")) {
            final String displayName = extractDisplayName(flat, uid);
            jdbc.update(
                    "UPDATE der.edge_user SET display_name = ?, updated_at = now() WHERE user_id = ?",
                    displayName, resolvedId);
        }
        persistUserAttributes(resolvedId, flat);
        return ResponseEntity.ok(Map.of(
                "httpStatus", "OK", "httpStatusCode", 200, "status", "OK",
                "message", "User " + uid + " patched",
                "response", Map.of("uid", uid, "responseType", "ObjectReport", "status", "OK")));
    }

    private java.util.UUID resolveUserUuid(final String uid) {
        try {
            final List<java.util.UUID> ids = jdbc.queryForList(
                    "SELECT user_id FROM der.edge_user "
                            + "WHERE dhis2_user_uid = ? OR user_id::text = ? OR username = ? LIMIT 1",
                    java.util.UUID.class, uid, uid, uid);
            return ids.isEmpty() ? null : ids.get(0);
        } catch (final RuntimeException ex) {
            return null;
        }
    }

    private static String extractPassword(final Map<String, Object> body) {
        if (body == null) {
            return null;
        }
        if (body.get("password") instanceof String s && !s.isBlank()) {
            return s;
        }
        if (body.get("userCredentials") instanceof Map<?, ?> uc
                && uc.get("password") instanceof String s && !s.isBlank()) {
            return s;
        }
        return null;
    }

    private void persistUserAttributes(final java.util.UUID userId, final Map<String, Object> body) {
        if (body == null || userId == null) {
            return;
        }
        for (final String f : List.of("firstName", "surname", "email", "phoneNumber")) {
            if (body.get(f) instanceof String s) {
                userSettings.upsert(userId, "profile:" + f, s);
            }
        }
        for (final String refField : List.of("userRoles", "userGroups", "organisationUnits",
                "dataViewOrganisationUnits", "teiSearchOrganisationUnits")) {
            if (body.get(refField) instanceof List<?> refs) {
                final List<String> ids = new ArrayList<>();
                for (final Object o : refs) {
                    if (o instanceof Map<?, ?> m && m.get("id") != null) {
                        ids.add(m.get("id").toString());
                    } else if (o instanceof String s && !s.isBlank()) {
                        ids.add(s);
                    }
                }
                userSettings.upsert(userId, "profile:" + refField, String.join(",", ids));
            }
        }
    }

    @DeleteMapping("/users/{uid}")
    public ResponseEntity<Map<String, Object>> deleteUser(
            final Authentication auth,
            @PathVariable("uid") final String uid) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        if (!isAdmin(principal)) {
            return ResponseEntity.status(403).body(Map.of(
                    "httpStatus", "Forbidden", "httpStatusCode", 403,
                    "status", "ERROR", "message", "ADMIN role required to delete users"));
        }
        final int updated = jdbc.update(
                "UPDATE der.edge_user SET enabled = false, updated_at = now() "
                        + "WHERE dhis2_user_uid = ? OR user_id::text = ? OR username = ?",
                uid, uid, uid);
        if (updated == 0) {
            return ResponseEntity.status(404).body(Map.of(
                    "httpStatus", "NotFound", "httpStatusCode", 404,
                    "status", "ERROR", "message", "User " + uid + " not found"));
        }
        return ResponseEntity.ok(Map.of(
                "httpStatus", "OK", "httpStatusCode", 200, "status", "OK",
                "message", "User " + uid + " disabled"));
    }

    private static boolean isAdmin(final EdgeUserPrincipal principal) {
        return principal.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
    }

    private static String extractUsername(final Map<String, Object> body) {
        if (body == null) {
            return null;
        }
        if (body.get("username") instanceof String s && !s.isBlank()) {
            return s.trim();
        }
        if (body.get("userCredentials") instanceof Map<?, ?> creds
                && creds.get("username") instanceof String s && !s.isBlank()) {
            return s.trim();
        }
        return null;
    }

    private static String extractDisplayName(final Map<String, Object> body, final String fallback) {
        if (body == null) {
            return fallback;
        }
        final String first = body.get("firstName") instanceof String f ? f.trim() : "";
        final String sur = body.get("surname") instanceof String s ? s.trim() : "";
        final String full = (first + " " + sur).trim();
        if (!full.isEmpty()) {
            return full;
        }
        if (body.get("displayName") instanceof String dn && !dn.isBlank()) {
            return dn.trim();
        }
        return fallback;
    }

    @GetMapping("/authorities")
    public ResponseEntity<Map<String, Object>> authorities(final Authentication auth) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final List<Map<String, String>> list = SYSTEM_AUTHORITIES.stream()
                .map(a -> Map.of("id", a, "name", a))
                .toList();
        return ResponseEntity.ok(Map.of("systemAuthorities", list));
    }

    // ---- /api/apiToken (User Profile App Personal Access Tokens) ----

    @GetMapping("/apiToken")
    public ResponseEntity<Map<String, Object>> listTokens(final Authentication auth) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, String> all = userSettings.readAll(principal.user().userId());
        final List<Map<String, Object>> tokens = new ArrayList<>();
        all.forEach((k, v) -> {
            if (k.startsWith(PAT_NS)) {
                try {
                    @SuppressWarnings("unchecked")
                    final Map<String, Object> m = MAPPER.readValue(v, Map.class);
                    tokens.add(m);
                } catch (final Exception ignored) { }
            }
        });
        return ResponseEntity.ok(Map.of(
                "pager", Map.of("page", 1, "pageSize", 50,
                        "pageCount", tokens.isEmpty() ? 0 : 1, "total", tokens.size()),
                "apiToken", tokens));
    }

    @PostMapping(path = "/apiToken", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> createToken(
            final Authentication auth,
            @RequestBody(required = false) final Map<String, Object> body) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final String uid = MetadataDiscoveryController.generateUid();
        final byte[] rand = new byte[24];
        RNG.nextBytes(rand);
        final String rawKey = "d2pat_" + Base64.getUrlEncoder().withoutPadding().encodeToString(rand);
        final Instant now = Instant.now();
        final long expireMs = body != null && body.get("expire") instanceof Number n
                ? n.longValue() : now.plus(30, ChronoUnit.DAYS).toEpochMilli();
        final Map<String, Object> stored = new LinkedHashMap<>();
        stored.put("id", uid);
        stored.put("created", now.toString());
        stored.put("lastUpdated", now.toString());
        stored.put("expire", expireMs);
        stored.put("type", "PERSONAL_ACCESS_TOKEN");
        stored.put("attributes", body != null && body.get("attributes") != null
                ? body.get("attributes") : List.of());
        try {
            userSettings.upsert(principal.user().userId(), PAT_NS + uid,
                    MAPPER.writeValueAsString(stored));
        } catch (final Exception ex) {
            return ResponseEntity.status(500).body(Map.of("message", ex.getMessage()));
        }
        final Map<String, Object> responseObj = new LinkedHashMap<>(stored);
        responseObj.put("key", rawKey);
        return ResponseEntity.status(201).body(Map.of(
                "httpStatus", "Created",
                "httpStatusCode", 201,
                "status", "OK",
                "response", responseObj));
    }

    @DeleteMapping("/apiToken/{uid}")
    public ResponseEntity<Map<String, Object>> deleteToken(
            final Authentication auth,
            @PathVariable("uid") final String uid) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        userSettings.delete(principal.user().userId(), PAT_NS + uid);
        return ResponseEntity.ok(Map.of("httpStatus", "OK", "status", "OK",
                "message", "API token " + uid + " deleted"));
    }

    // ---- helpers ----

    private List<JsonNode> loadUsers() {
        final List<JsonNode> out = new ArrayList<>();
        try {
            jdbc.query(
                    "SELECT user_id, username, display_name, dhis2_user_uid, enabled, "
                            + "created_at, updated_at FROM der.edge_user ORDER BY username",
                    rs -> {
                        final String id = rs.getString("dhis2_user_uid") != null
                                && !rs.getString("dhis2_user_uid").isBlank()
                                ? rs.getString("dhis2_user_uid") : rs.getString("user_id");
                        final String username = rs.getString("username");
                        final String displayName = rs.getString("display_name") != null
                                ? rs.getString("display_name") : username;
                        final boolean disabled = !rs.getBoolean("enabled");
                        final java.util.UUID userId = (java.util.UUID) rs.getObject("user_id");
                        final Map<String, String> prefs = userId != null
                                ? userSettings.readAll(userId) : Map.of();
                        final ObjectNode u = MAPPER.createObjectNode();
                        u.put("id", id);
                        u.put("username", username);
                        u.put("name", displayName);
                        u.put("displayName", displayName);
                        u.put("firstName", prefs.getOrDefault("profile:firstName", displayName));
                        u.put("surname", prefs.getOrDefault("profile:surname", ""));
                        if (prefs.containsKey("profile:email")) {
                            u.put("email", prefs.get("profile:email"));
                        }
                        if (prefs.containsKey("profile:phoneNumber")) {
                            u.put("phoneNumber", prefs.get("profile:phoneNumber"));
                        }
                        u.put("disabled", disabled);
                        if (rs.getTimestamp("created_at") != null) {
                            u.put("created", rs.getTimestamp("created_at").toInstant().toString());
                        }
                        if (rs.getTimestamp("updated_at") != null) {
                            u.put("lastUpdated", rs.getTimestamp("updated_at").toInstant().toString());
                        }
                        final com.fasterxml.jackson.databind.node.ArrayNode rolesArr =
                                csvToRefArray(prefs.get("profile:userRoles"));
                        u.set("userCredentials", MAPPER.createObjectNode()
                                .put("id", id).put("username", username).put("disabled", disabled)
                                .set("userRoles", rolesArr));
                        u.set("userRoles", rolesArr);
                        u.set("userGroups", csvToRefArray(prefs.get("profile:userGroups")));
                        u.set("organisationUnits", csvToRefArray(prefs.get("profile:organisationUnits")));
                        u.set("dataViewOrganisationUnits",
                                csvToRefArray(prefs.get("profile:dataViewOrganisationUnits")));
                        u.set("teiSearchOrganisationUnits",
                                csvToRefArray(prefs.get("profile:teiSearchOrganisationUnits")));
                        u.set("access", MAPPER.createObjectNode()
                                .put("read", true).put("update", true)
                                .put("delete", true).put("manage", true));
                        out.add(u);
                    });
        } catch (final RuntimeException ignored) {
            // mock-safe
        }
        return out;
    }

    private static com.fasterxml.jackson.databind.node.ArrayNode csvToRefArray(final String csv) {
        final com.fasterxml.jackson.databind.node.ArrayNode arr = MAPPER.createArrayNode();
        if (csv != null && !csv.isBlank()) {
            for (final String id : csv.split(",")) {
                final String t = id.trim();
                if (!t.isEmpty()) {
                    arr.add(MAPPER.createObjectNode().put("id", t));
                }
            }
        }
        return arr;
    }
}
