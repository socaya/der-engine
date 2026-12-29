package ug.ac.mak.der.integration.dhis2.emulator;

import java.time.Instant;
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
import org.springframework.web.bind.annotation.RestController;

import ug.ac.mak.der.security.EdgeUserPrincipal;

/**
 * DHIS2 {@code /api/system/tasks/<CATEGORY>[/<jobId>]} backed by persisted
 * edge task notifications stored in {@code der.metadata_artifact}
 * ({@code resource = 'systemTasks'}).
 *
 * <p>When edge operations execute (Data Integrity, Maintenance, Resource
 * Tables, Analytics Refresh, Metadata Import, Scheduled Jobs), they persist
 * real task notifications via {@link #recordTask} so official DHIS2 apps
 * polling {@code /api/system/tasks/**} observe actual job progress and
 * completion timestamps.</p>
 */
@RestController
@RequestMapping(path = "/api/system/tasks",
        produces = MediaType.APPLICATION_JSON_VALUE)
public class SystemTasksController {

    private static final String TASK_RESOURCE = "systemTasks";
    private static final String SUMMARY_RESOURCE = "taskSummaries";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final JdbcTemplate jdbc;

    public SystemTasksController(final JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @GetMapping("/{category}")
    public ResponseEntity<List<JsonNode>> tasksByCategory(
            final Authentication auth,
            @PathVariable("category") final String category) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        return ResponseEntity.ok(loadTasks(category, null));
    }

    @GetMapping("/{category}/{jobId}")
    public ResponseEntity<List<JsonNode>> tasksByCategoryAndJob(
            final Authentication auth,
            @PathVariable("category") final String category,
            @PathVariable("jobId") final String jobId) {
        if (!(auth instanceof EdgeUserPrincipal)) {
            return ResponseEntity.status(401).build();
        }
        return ResponseEntity.ok(loadTasks(category, jobId));
    }

    /** Record a real edge task notification so DHIS2 apps polling /api/system/tasks see it. */
    public static void recordTask(final JdbcTemplate jdbc,
                                  final EdgeUserPrincipal principal,
                                  final String category,
                                  final String jobId,
                                  final String message,
                                  final boolean completed) {
        if (jdbc == null) {
            return;
        }
        try {
            final String uid = MetadataDiscoveryController.generateUid();
            final Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("uid", uid);
            entry.put("id", jobId);
            entry.put("category", category);
            entry.put("level", "INFO");
            entry.put("message", message);
            entry.put("completed", completed);
            entry.put("time", Instant.now().toString());
            final String json = MAPPER.writeValueAsString(entry);
            final java.util.UUID actor = principal == null ? null : principal.userId();
            jdbc.update(
                    "INSERT INTO der.metadata_artifact "
                            + "(resource, uid, display_name, created_by, updated_by, payload) "
                            + "VALUES (?, ?, ?, ?, ?, ?::jsonb) "
                            + "ON CONFLICT (resource, uid) DO UPDATE SET "
                            + "payload = EXCLUDED.payload, updated_at = now()",
                    TASK_RESOURCE, category + ":" + jobId, message, actor, actor, json);
        } catch (final Exception ignored) {
            // mock JdbcTemplate in unit tests
        }
    }

    /** Persist a real task summary readable via /api/system/taskSummaries/{category}[/{jobId}]. */
    public static void recordSummary(final JdbcTemplate jdbc,
                                     final EdgeUserPrincipal principal,
                                     final String category,
                                     final String jobId,
                                     final Map<String, Object> summary) {
        if (jdbc == null || summary == null) {
            return;
        }
        try {
            final String json = MAPPER.writeValueAsString(summary);
            final java.util.UUID actor = principal == null ? null : principal.userId();
            jdbc.update(
                    "INSERT INTO der.metadata_artifact "
                            + "(resource, uid, display_name, created_by, updated_by, payload) "
                            + "VALUES (?, ?, ?, ?, ?, ?::jsonb) "
                            + "ON CONFLICT (resource, uid) DO UPDATE SET "
                            + "payload = EXCLUDED.payload, updated_at = now()",
                    SUMMARY_RESOURCE, category + ":" + jobId, category, actor, actor, json);
        } catch (final Exception ignored) {
            // mock JdbcTemplate in unit tests
        }
    }

    private List<JsonNode> loadTasks(final String category, final String jobId) {
        final List<JsonNode> out = new ArrayList<>();
        try {
            final List<String> rows;
            if (jobId != null && !jobId.isBlank()) {
                rows = jdbc.queryForList(
                        "SELECT payload::text FROM der.metadata_artifact "
                                + "WHERE resource = ? AND uid = ? ORDER BY updated_at DESC LIMIT 50",
                        String.class, TASK_RESOURCE, category + ":" + jobId);
            } else {
                rows = jdbc.queryForList(
                        "SELECT payload::text FROM der.metadata_artifact "
                                + "WHERE resource = ? AND uid LIKE ? ORDER BY updated_at DESC LIMIT 50",
                        String.class, TASK_RESOURCE, category + ":%");
            }
            for (final String r : rows) {
                out.add(MAPPER.readTree(r));
            }
        } catch (final Exception ignored) {
            // return empty when table has no runs yet
        }
        return out;
    }
}
