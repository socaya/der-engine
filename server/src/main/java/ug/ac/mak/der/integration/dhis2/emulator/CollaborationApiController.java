package ug.ac.mak.der.integration.dhis2.emulator;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ug.ac.mak.der.security.EdgeUserPrincipal;

/**
 * Official DHIS2 collaboration &amp; usage-analytics surfaces:
 * <ul>
 *   <li><b>Interpretations</b> ({@code /api/interpretations/**}) — used by Interpretations, Dashboard, Data Visualizer, Maps, and Line Listing</li>
 *   <li><b>Messaging</b> ({@code /api/messageConversations/**}) — used by the Messaging App</li>
 *   <li><b>Usage Analytics</b> ({@code /api/dataStatistics/**}) — used by Usage Analytics, Dashboard, DV, Maps, and Line Listing</li>
 * </ul>
 */
@RestController
@RequestMapping(path = "/api", produces = MediaType.APPLICATION_JSON_VALUE)
public class CollaborationApiController {

    private static final String STAT_NS = "stat:";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final JdbcTemplate jdbc;
    private final SystemSettingsRepository settings;

    public CollaborationApiController(final JdbcTemplate jdbc,
                                      final SystemSettingsRepository settings) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.settings = Objects.requireNonNull(settings, "settings");
    }

    // ---- Interpretations ----

    @GetMapping("/interpretations")
    public ResponseEntity<Map<String, Object>> listInterpretations(
            final Authentication auth,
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
        final List<JsonNode> all = loadArtifacts("interpretations");
        List<JsonNode> filtered = MetadataFilterEngine.filter(all, filters, rootJunction, query);
        filtered = MetadataFilterEngine.sort(filtered, order);
        return ResponseEntity.ok(MetadataFilterEngine.paginate(
                "interpretations", filtered, paging, page, pageSize));
    }

    @GetMapping("/interpretations/{uid}")
    public ResponseEntity<?> getInterpretation(final Authentication auth,
                                               @PathVariable("uid") final String uid) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, Object> row = loadArtifactMap("interpretations", uid);
        return row == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(row);
    }

    @PostMapping({
            "/interpretations/{type}/{objectId}",
            "/interpretations"
    })
    public ResponseEntity<Map<String, Object>> createInterpretation(
            final Authentication auth,
            @PathVariable(name = "type", required = false) final String type,
            @PathVariable(name = "objectId", required = false) final String objectId,
            @RequestBody(required = false) final String rawBody) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final String uid = MetadataDiscoveryController.generateUid();
        final String text = extractText(rawBody);
        final String now = Instant.now().toString();
        final Map<String, Object> obj = new LinkedHashMap<>();
        obj.put("id", uid);
        obj.put("text", text);
        obj.put("created", now);
        obj.put("lastUpdated", now);
        obj.put("likes", 0);
        obj.put("likedBy", List.of());
        obj.put("comments", List.of());
        obj.put("createdBy", userRef(principal));
        obj.put("user", userRef(principal));
        obj.put("access", Map.of("read", true, "update", true, "write", true, "delete", true, "manage", true));
        if (type != null && objectId != null) {
            obj.put(type, Map.of("id", objectId));
            obj.put("type", mapInterpretationType(type));
        }
        saveArtifact("interpretations", uid, text.length() > 80 ? text.substring(0, 80) : text,
                principal, obj);
        return ResponseEntity.status(201).body(Map.of(
                "httpStatus", "Created", "httpStatusCode", 201,
                "status", "OK", "response", Map.of("uid", uid)));
    }

    @PutMapping("/interpretations/{uid}")
    public ResponseEntity<Map<String, Object>> updateInterpretation(
            final Authentication auth,
            @PathVariable("uid") final String uid,
            @RequestBody(required = false) final String rawBody) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, Object> existing = loadArtifactMap("interpretations", uid);
        if (existing == null) {
            return ResponseEntity.notFound().build();
        }
        existing.put("text", extractText(rawBody));
        existing.put("lastUpdated", Instant.now().toString());
        saveArtifact("interpretations", uid, String.valueOf(existing.get("text")), principal, existing);
        return ResponseEntity.ok(Map.of("httpStatus", "OK", "status", "OK"));
    }

    @DeleteMapping("/interpretations/{uid}")
    public ResponseEntity<Map<String, Object>> deleteInterpretation(
            final Authentication auth,
            @PathVariable("uid") final String uid) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        jdbc.update("DELETE FROM der.metadata_artifact WHERE resource = 'interpretations' AND uid = ?", uid);
        return ResponseEntity.ok(Map.of("httpStatus", "OK", "status", "OK"));
    }

    @PostMapping("/interpretations/{uid}/comments")
    public ResponseEntity<Map<String, Object>> addComment(
            final Authentication auth,
            @PathVariable("uid") final String uid,
            @RequestBody(required = false) final String rawBody) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, Object> existing = loadArtifactMap("interpretations", uid);
        if (existing == null) {
            return ResponseEntity.notFound().build();
        }
        final String commentUid = MetadataDiscoveryController.generateUid();
        final String now = Instant.now().toString();
        final Map<String, Object> comment = new LinkedHashMap<>();
        comment.put("id", commentUid);
        comment.put("text", extractText(rawBody));
        comment.put("created", now);
        comment.put("lastUpdated", now);
        comment.put("createdBy", userRef(principal));
        comment.put("user", userRef(principal));
        @SuppressWarnings("unchecked")
        final List<Map<String, Object>> comments = existing.get("comments") instanceof List<?> l
                ? new ArrayList<>((List<Map<String, Object>>) l) : new ArrayList<>();
        comments.add(comment);
        existing.put("comments", comments);
        existing.put("lastUpdated", now);
        saveArtifact("interpretations", uid, String.valueOf(existing.get("text")), principal, existing);
        return ResponseEntity.status(201).body(Map.of(
                "httpStatus", "Created", "httpStatusCode", 201,
                "status", "OK", "response", Map.of("uid", commentUid)));
    }

    @PutMapping("/interpretations/{uid}/comments/{commentUid}")
    @SuppressWarnings("unchecked")
    public ResponseEntity<Map<String, Object>> updateComment(
            final Authentication auth,
            @PathVariable("uid") final String uid,
            @PathVariable("commentUid") final String commentUid,
            @RequestBody(required = false) final String rawBody) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, Object> existing = loadArtifactMap("interpretations", uid);
        if (existing == null) {
            return ResponseEntity.notFound().build();
        }
        final String now = Instant.now().toString();
        if (existing.get("comments") instanceof List<?> list) {
            for (final Object o : list) {
                if (o instanceof Map<?, ?> m && commentUid.equals(m.get("id"))) {
                    final Map<String, Object> mut = (Map<String, Object>) m;
                    mut.put("text", extractText(rawBody));
                    mut.put("lastUpdated", now);
                }
            }
            existing.put("lastUpdated", now);
            saveArtifact("interpretations", uid, String.valueOf(existing.get("text")), principal, existing);
        }
        return ResponseEntity.ok(Map.of("httpStatus", "OK", "status", "OK"));
    }

    private static String mapInterpretationType(final String rawType) {
        return switch (rawType) {
            case "eventVisualization" -> "EVENT_VISUALIZATION";
            case "eventChart" -> "EVENT_CHART";
            case "eventReport" -> "EVENT_REPORT";
            case "reportTable" -> "REPORT_TABLE";
            case "dataSetReport" -> "DATASET_REPORT";
            default -> rawType.toUpperCase(java.util.Locale.ROOT);
        };
    }

    @DeleteMapping("/interpretations/{uid}/comments/{commentUid}")
    public ResponseEntity<Map<String, Object>> deleteComment(
            final Authentication auth,
            @PathVariable("uid") final String uid,
            @PathVariable("commentUid") final String commentUid) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, Object> existing = loadArtifactMap("interpretations", uid);
        if (existing == null) {
            return ResponseEntity.notFound().build();
        }
        if (existing.get("comments") instanceof List<?> list) {
            final List<?> kept = list.stream()
                    .filter(c -> !(c instanceof Map<?, ?> m && commentUid.equals(m.get("id"))))
                    .toList();
            existing.put("comments", kept);
            saveArtifact("interpretations", uid, String.valueOf(existing.get("text")), principal, existing);
        }
        return ResponseEntity.ok(Map.of("httpStatus", "OK", "status", "OK"));
    }

    @PostMapping("/interpretations/{uid}/like")
    public ResponseEntity<Map<String, Object>> likeInterpretation(
            final Authentication auth, @PathVariable("uid") final String uid) {
        return toggleLike(auth, uid, true);
    }

    @DeleteMapping("/interpretations/{uid}/like")
    public ResponseEntity<Map<String, Object>> unlikeInterpretation(
            final Authentication auth, @PathVariable("uid") final String uid) {
        return toggleLike(auth, uid, false);
    }

    private ResponseEntity<Map<String, Object>> toggleLike(
            final Authentication auth, final String uid, final boolean add) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, Object> existing = loadArtifactMap("interpretations", uid);
        if (existing == null) {
            return ResponseEntity.notFound().build();
        }
        final String myId = principal.user().userId().toString();
        final List<Map<String, Object>> likedBy = new ArrayList<>();
        boolean present = false;
        if (existing.get("likedBy") instanceof List<?> list) {
            for (final Object o : list) {
                if (o instanceof Map<?, ?> m) {
                    if (myId.equals(String.valueOf(m.get("id")))) {
                        present = true;
                        if (!add) {
                            continue;
                        }
                    }
                    final Map<String, Object> copy = new LinkedHashMap<>();
                    m.forEach((k, v) -> copy.put(String.valueOf(k), v));
                    likedBy.add(copy);
                }
            }
        }
        if (add && !present) {
            likedBy.add(userRef(principal));
        }
        existing.put("likedBy", likedBy);
        existing.put("likes", likedBy.size());
        saveArtifact("interpretations", uid, String.valueOf(existing.get("text")), principal, existing);
        return ResponseEntity.ok(Map.of("httpStatus", "OK", "status", "OK"));
    }

    // ---- Message Conversations (Messaging App) ----

    @GetMapping("/messageConversations")
    public ResponseEntity<Map<String, Object>> listMessages(
            final Authentication auth,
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
        final List<JsonNode> all = loadArtifacts("messageConversations");
        List<JsonNode> filtered = MetadataFilterEngine.filter(all, filters, rootJunction, query);
        filtered = MetadataFilterEngine.sort(filtered, order);
        return ResponseEntity.ok(MetadataFilterEngine.paginate(
                "messageConversations", filtered, paging, page, pageSize));
    }

    @GetMapping("/messageConversations/{uid}")
    public ResponseEntity<?> getMessage(final Authentication auth,
                                        @PathVariable("uid") final String uid) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, Object> row = loadArtifactMap("messageConversations", uid);
        return row == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(row);
    }

    @PostMapping(path = "/messageConversations", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> createMessage(
            final Authentication auth,
            @RequestBody final Map<String, Object> body) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final String uid = MetadataDiscoveryController.generateUid();
        final String now = Instant.now().toString();
        final String subject = String.valueOf(body.getOrDefault("subject", "(no subject)"));
        final String text = String.valueOf(body.getOrDefault("text", ""));
        final Map<String, Object> firstMsg = new LinkedHashMap<>();
        firstMsg.put("id", MetadataDiscoveryController.generateUid());
        firstMsg.put("text", text);
        firstMsg.put("created", now);
        firstMsg.put("sender", userRef(principal));
        final Map<String, Object> conv = new LinkedHashMap<>(body);
        conv.put("id", uid);
        conv.put("displayName", subject);
        conv.put("subject", subject);
        conv.put("messageType", body.getOrDefault("messageType", "PRIVATE"));
        conv.put("status", body.getOrDefault("status", "OPEN"));
        conv.put("priority", body.getOrDefault("priority", "NONE"));
        conv.put("read", true);
        conv.put("created", now);
        conv.put("lastUpdated", now);
        conv.put("lastMessage", now);
        conv.put("lastSender", userRef(principal));
        conv.put("messages", List.of(firstMsg));
        saveArtifact("messageConversations", uid, subject, principal, conv);
        return ResponseEntity.status(201).body(Map.of(
                "httpStatus", "Created", "httpStatusCode", 201,
                "status", "OK", "response", Map.of("uid", uid)));
    }

    @PostMapping("/messageConversations/feedback")
    public ResponseEntity<Map<String, Object>> createFeedback(
            final Authentication auth,
            @RequestParam(name = "subject", defaultValue = "Feedback") final String subject,
            @RequestBody(required = false) final String text) {
        return createMessage(auth, Map.of(
                "subject", subject,
                "text", extractText(text),
                "messageType", "TICKET"));
    }

    @PostMapping("/messageConversations/{uid}")
    public ResponseEntity<Map<String, Object>> replyMessage(
            final Authentication auth,
            @PathVariable("uid") final String uid,
            @RequestBody(required = false) final String rawBody) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, Object> conv = loadArtifactMap("messageConversations", uid);
        if (conv == null) {
            return ResponseEntity.notFound().build();
        }
        final String now = Instant.now().toString();
        final Map<String, Object> msg = new LinkedHashMap<>();
        msg.put("id", MetadataDiscoveryController.generateUid());
        msg.put("text", extractText(rawBody));
        msg.put("created", now);
        msg.put("sender", userRef(principal));
        @SuppressWarnings("unchecked")
        final List<Map<String, Object>> msgs = conv.get("messages") instanceof List<?> l
                ? new ArrayList<>((List<Map<String, Object>>) l) : new ArrayList<>();
        msgs.add(msg);
        conv.put("messages", msgs);
        conv.put("lastUpdated", now);
        conv.put("lastMessage", now);
        saveArtifact("messageConversations", uid, String.valueOf(conv.get("subject")), principal, conv);
        return ResponseEntity.ok(Map.of("httpStatus", "OK", "status", "OK"));
    }

    @PostMapping("/messageConversations/read")
    public ResponseEntity<Map<String, Object>> markRead(
            final Authentication auth, @RequestBody(required = false) final List<String> uids) {
        return setReadFlag(auth, uids, true);
    }

    @PostMapping("/messageConversations/unread")
    public ResponseEntity<Map<String, Object>> markUnread(
            final Authentication auth, @RequestBody(required = false) final List<String> uids) {
        return setReadFlag(auth, uids, false);
    }

    @PutMapping("/messageConversations/{uid}/priority")
    public ResponseEntity<Map<String, Object>> setPriority(
            final Authentication auth,
            @PathVariable("uid") final String uid,
            @RequestParam("messageConversationPriority") final String priority) {
        return updateMessageField(auth, uid, "priority", priority);
    }

    @PutMapping("/messageConversations/{uid}/status")
    public ResponseEntity<Map<String, Object>> setStatus(
            final Authentication auth,
            @PathVariable("uid") final String uid,
            @RequestParam("messageConversationStatus") final String status) {
        return updateMessageField(auth, uid, "status", status);
    }

    @DeleteMapping("/messageConversations/{uid}")
    public ResponseEntity<Map<String, Object>> deleteMessage(
            final Authentication auth, @PathVariable("uid") final String uid) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        jdbc.update("DELETE FROM der.metadata_artifact WHERE resource = 'messageConversations' AND uid = ?", uid);
        return ResponseEntity.ok(Map.of("httpStatus", "OK", "status", "OK"));
    }

    // ---- Usage Analytics (/api/dataStatistics) ----

    @PostMapping("/dataStatistics")
    public ResponseEntity<Map<String, Object>> recordStatistic(
            final Authentication auth,
            @RequestParam(name = "eventType", defaultValue = "VISUALIZATION_VIEW") final String eventType,
            @RequestParam(name = "favorite", required = false) final String favoriteUid) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final String key = STAT_NS + eventType + ":" + (favoriteUid == null ? "all" : favoriteUid);
        final String prev = settings.read(key);
        long next = 1;
        if (prev != null) {
            try {
                next = Long.parseLong(prev) + 1;
            } catch (final NumberFormatException ignored) { }
        }
        settings.upsert(key, Long.toString(next), principal.user().userId());
        return ResponseEntity.status(201).body(Map.of("httpStatus", "Created", "status", "OK"));
    }

    @GetMapping("/dataStatistics")
    public ResponseEntity<List<Map<String, Object>>> dataStatistics(final Authentication auth) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        long mapViews = 0;
        long visViews = 0;
        long dashboardViews = 0;
        long eventVisViews = 0;
        for (final Map.Entry<String, String> e : settings.readAll().entrySet()) {
            if (!e.getKey().startsWith(STAT_NS)) {
                continue;
            }
            long n = 0;
            try {
                n = Long.parseLong(e.getValue());
            } catch (final NumberFormatException ignored) { }
            final String rest = e.getKey().substring(STAT_NS.length());
            if (rest.startsWith("MAP_VIEW:")) {
                mapViews += n;
            } else if (rest.startsWith("DASHBOARD_VIEW:")) {
                dashboardViews += n;
            } else if (rest.startsWith("EVENT_VISUALIZATION_VIEW:")
                    || rest.startsWith("EVENT_REPORT_VIEW:")
                    || rest.startsWith("EVENT_CHART_VIEW:")) {
                eventVisViews += n;
            } else {
                visViews += n;
            }
        }
        final long totalViews = mapViews + visViews + dashboardViews + eventVisViews;
        final Map<String, Object> bucket = new LinkedHashMap<>();
        final java.time.LocalDate today = java.time.LocalDate.now();
        bucket.put("year", today.getYear());
        bucket.put("month", today.getMonthValue());
        bucket.put("day", today.getDayOfMonth());
        bucket.put("mapViews", mapViews);
        bucket.put("visualizationViews", visViews);
        bucket.put("eventVisualizationViews", eventVisViews);
        bucket.put("dashboardViews", dashboardViews);
        bucket.put("totalViews", totalViews);
        bucket.put("savedVisualizations", safeArtifactCount("visualizations"));
        bucket.put("savedMaps", safeArtifactCount("maps"));
        bucket.put("savedDashboards", safeArtifactCount("dashboards"));
        bucket.put("savedEventVisualizations", safeArtifactCount("eventVisualizations"));
        bucket.put("activeUsers", safeTableCount("der.edge_user WHERE enabled = true"));
        bucket.put("users", safeTableCount("der.edge_user"));
        return ResponseEntity.ok(List.of(bucket));
    }

    private long safeArtifactCount(final String resource) {
        try {
            final Long c = jdbc.queryForObject(
                    "SELECT count(*) FROM der.metadata_artifact WHERE resource = ?",
                    Long.class, resource);
            return c == null ? 0L : c;
        } catch (final Exception ignored) {
            return 0L;
        }
    }

    private long safeTableCount(final String tableExpr) {
        try {
            final Long c = jdbc.queryForObject("SELECT count(*) FROM " + tableExpr, Long.class);
            return c == null ? 0L : c;
        } catch (final Exception ignored) {
            return 0L;
        }
    }

    @GetMapping("/dataStatistics/favorites")
    public ResponseEntity<List<Map<String, Object>>> favoriteStatistics(
            final Authentication auth,
            @RequestParam(name = "eventType", required = false) final String eventType,
            @RequestParam(name = "pageSize", defaultValue = "25") final int pageSize) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, String> all = settings.readAll();
        final List<Map<String, Object>> out = new ArrayList<>();
        for (final Map.Entry<String, String> e : all.entrySet()) {
            if (!e.getKey().startsWith(STAT_NS)) {
                continue;
            }
            final String rest = e.getKey().substring(STAT_NS.length());
            final int colon = rest.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            final String type = rest.substring(0, colon);
            final String id = rest.substring(colon + 1);
            if ("all".equals(id)) {
                continue;
            }
            if (eventType != null && !eventType.isBlank() && !eventType.equalsIgnoreCase(type)) {
                continue;
            }
            long views = 0;
            try {
                views = Long.parseLong(e.getValue());
            } catch (final NumberFormatException ignored) { }
            out.add(Map.of("id", id, "name", id, "views", views, "position", out.size() + 1));
        }
        out.sort((a, b) -> Long.compare((Long) b.get("views"), (Long) a.get("views")));
        return ResponseEntity.ok(out.subList(0, Math.min(out.size(), Math.max(1, pageSize))));
    }

    @GetMapping("/dataStatistics/favorites/{uid}")
    public ResponseEntity<Map<String, Object>> favoriteStatisticByUid(
            final Authentication auth,
            @PathVariable("uid") final String uid) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        long views = 0;
        for (final Map.Entry<String, String> e : settings.readAll().entrySet()) {
            if (e.getKey().startsWith(STAT_NS) && e.getKey().endsWith(":" + uid)) {
                try {
                    views += Long.parseLong(e.getValue());
                } catch (final NumberFormatException ignored) { }
            }
        }
        return ResponseEntity.ok(Map.of(
                "id", uid,
                "name", uid,
                "views", views,
                "position", 1));
    }

    // ---- helpers ----

    private ResponseEntity<Map<String, Object>> setReadFlag(
            final Authentication auth, final List<String> uids, final boolean read) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final List<String> marked = new ArrayList<>();
        if (uids != null) {
            for (final String uid : uids) {
                final Map<String, Object> conv = loadArtifactMap("messageConversations", uid);
                if (conv != null) {
                    conv.put("read", read);
                    saveArtifact("messageConversations", uid,
                            String.valueOf(conv.get("subject")), principal, conv);
                    marked.add(uid);
                }
            }
        }
        return ResponseEntity.ok(Map.of(read ? "markedRead" : "markedUnread", marked));
    }

    private ResponseEntity<Map<String, Object>> updateMessageField(
            final Authentication auth, final String uid, final String field, final String val) {
        if (!(auth instanceof EdgeUserPrincipal principal)) {
            return ResponseEntity.status(401).build();
        }
        final Map<String, Object> conv = loadArtifactMap("messageConversations", uid);
        if (conv == null) {
            return ResponseEntity.notFound().build();
        }
        conv.put(field, val);
        conv.put("lastUpdated", Instant.now().toString());
        saveArtifact("messageConversations", uid, String.valueOf(conv.get("subject")), principal, conv);
        return ResponseEntity.ok(Map.of("httpStatus", "OK", "status", "OK"));
    }

    private List<JsonNode> loadArtifacts(final String resource) {
        try {
            final List<String> rows = jdbc.queryForList(
                    "SELECT payload::text FROM der.metadata_artifact WHERE resource = ? "
                            + "ORDER BY updated_at DESC",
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

    @SuppressWarnings("unchecked")
    private Map<String, Object> loadArtifactMap(final String resource, final String uid) {
        try {
            final String raw = jdbc.queryForObject(
                    "SELECT payload::text FROM der.metadata_artifact WHERE resource = ? AND uid = ?",
                    String.class, resource, uid);
            return raw == null ? null : MAPPER.readValue(raw, Map.class);
        } catch (final EmptyResultDataAccessException ex) {
            return null;
        } catch (final Exception ex) {
            return null;
        }
    }

    private void saveArtifact(final String resource, final String uid, final String displayName,
                              final EdgeUserPrincipal principal, final Map<String, Object> body) {
        try {
            final String json = MAPPER.writeValueAsString(body);
            jdbc.update(
                    "INSERT INTO der.metadata_artifact "
                            + "(resource, uid, display_name, created_by, updated_by, payload) "
                            + "VALUES (?, ?, ?, ?, ?, ?::jsonb) "
                            + "ON CONFLICT (resource, uid) DO UPDATE SET "
                            + "display_name = EXCLUDED.display_name, "
                            + "updated_by = EXCLUDED.updated_by, updated_at = now(), "
                            + "payload = EXCLUDED.payload",
                    resource, uid, displayName, principal.userId(), principal.userId(), json);
        } catch (final Exception ex) {
            throw new IllegalStateException("failed to persist " + resource, ex);
        }
    }

    private static Map<String, Object> userRef(final EdgeUserPrincipal p) {
        return Map.of(
                "id", p.user().userId().toString(),
                "username", p.user().username(),
                "displayName", p.user().displayName());
    }

    private static String extractText(final String raw) {
        if (raw == null) {
            return "";
        }
        final String t = raw.trim();
        if (t.startsWith("{")) {
            try {
                final JsonNode n = MAPPER.readTree(t);
                if (n.has("text")) {
                    return n.get("text").asText("");
                }
            } catch (final Exception ignored) { }
        }
        return t;
    }
}
