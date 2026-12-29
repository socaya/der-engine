package ug.ac.mak.der.management.activity;

import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Unified recent-activity feed and detail lookup for DC-04 "Recent work".
 *
 * <p>Merges real operational records authored by the signed-in user across
 * DER's local edge database so the operator sees their clinical data capture,
 * sync submissions, distributed workflows, tracker events, and account/security
 * events in one chronological stream — never limited to sign-ins alone.</p>
 */
@Service
public class ActivityService {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() { };

    private final JdbcTemplate jdbc;

    public ActivityService(final JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    public List<ActivityEntry> recentForUser(final UUID userId, final int limit) {
        final int capped = Math.max(1, Math.min(limit, 100));
        final List<ActivityEntry> merged = new ArrayList<>();
        merged.addAll(loadAuditEntries(userId, capped));
        merged.addAll(loadJournalEntries(userId, capped));
        merged.addAll(loadWorkflowEntries(userId, capped));
        merged.addAll(loadTrackerEventEntries(userId, capped));
        merged.sort(Comparator.comparing(ActivityEntry::observedAt).reversed());
        if (merged.size() > capped) {
            return List.copyOf(merged.subList(0, capped));
        }
        return List.copyOf(merged);
    }

    public Optional<ActivityEntry> findDetailForUser(final UUID userId,
                                                     final boolean isAdmin,
                                                     final String rawId) {
        if (rawId == null || rawId.isBlank()) {
            return Optional.empty();
        }
        final String trimmed = rawId.trim();
        if (trimmed.startsWith("journal:")) {
            return findJournalDetail(userId, isAdmin, trimmed.substring("journal:".length()));
        }
        if (trimmed.startsWith("workflow:")) {
            return findWorkflowDetail(userId, isAdmin, trimmed.substring("workflow:".length()));
        }
        if (trimmed.startsWith("event:")) {
            return findTrackerEventDetail(userId, isAdmin, trimmed.substring("event:".length()));
        }
        final String auditPart = trimmed.startsWith("audit:")
                ? trimmed.substring("audit:".length()) : trimmed;
        try {
            final long auditId = Long.parseLong(auditPart);
            return findAuditDetail(userId, isAdmin, auditId);
        } catch (final NumberFormatException ex) {
            return Optional.empty();
        }
    }

    // -------------------------------------------------------------------------
    // Source 1: Security & account audit log (der.security_audit)
    // -------------------------------------------------------------------------

    private List<ActivityEntry> loadAuditEntries(final UUID userId, final int limit) {
        try {
            return jdbc.query(
                    "SELECT audit_id, event_type, outcome, observed_at, "
                            + "client_ip::text AS client_ip, user_agent, "
                            + "subject_user_id::text AS subject_user_id, detail::text AS detail "
                            + "FROM der.security_audit "
                            + "WHERE actor_user_id = ? "
                            + "ORDER BY observed_at DESC LIMIT ?",
                    this::mapAuditRow,
                    userId,
                    limit);
        } catch (final RuntimeException ex) {
            return List.of();
        }
    }

    private Optional<ActivityEntry> findAuditDetail(final UUID userId,
                                                    final boolean isAdmin,
                                                    final long auditId) {
        try {
            final String sql = isAdmin
                    ? "SELECT audit_id, event_type, outcome, observed_at, "
                            + "client_ip::text AS client_ip, user_agent, "
                            + "subject_user_id::text AS subject_user_id, detail::text AS detail "
                            + "FROM der.security_audit WHERE audit_id = ?"
                    : "SELECT audit_id, event_type, outcome, observed_at, "
                            + "client_ip::text AS client_ip, user_agent, "
                            + "subject_user_id::text AS subject_user_id, detail::text AS detail "
                            + "FROM der.security_audit WHERE audit_id = ? AND actor_user_id = ?";
            final List<ActivityEntry> rows = isAdmin
                    ? jdbc.query(sql, this::mapAuditRow, auditId)
                    : jdbc.query(sql, this::mapAuditRow, auditId, userId);
            return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
        } catch (final RuntimeException ex) {
            return Optional.empty();
        }
    }

    private ActivityEntry mapAuditRow(final ResultSet rs, final int rowNum) throws java.sql.SQLException {
        final long auditId = rs.getLong("audit_id");
        final String eventType = rs.getString("event_type");
        final String outcome = rs.getString("outcome");
        final Instant observedAt = toInstant(rs.getTimestamp("observed_at"));
        final String clientIp = safeString(rs, "client_ip");
        final String userAgent = safeString(rs, "user_agent");
        final String subjectUserId = safeString(rs, "subject_user_id");
        final Map<String, Object> rawDetail = parseJsonMap(safeString(rs, "detail"));

        final Map<String, Object> details = new LinkedHashMap<>();
        details.put("auditId", auditId);
        details.put("eventType", eventType);
        if (clientIp != null && !clientIp.isBlank()) {
            details.put("clientIp", clientIp);
        }
        if (userAgent != null && !userAgent.isBlank()) {
            details.put("userAgent", summarizeUserAgent(userAgent));
            details.put("rawUserAgent", userAgent);
        }
        if (subjectUserId != null && !subjectUserId.isBlank()) {
            details.put("subjectUserId", subjectUserId);
        }
        for (final Map.Entry<String, Object> e : rawDetail.entrySet()) {
            if (!isSensitiveKey(e.getKey()) && e.getValue() != null) {
                details.putIfAbsent(e.getKey(), e.getValue());
            }
        }

        final String category = classifyAuditCategory(eventType);
        final String title = humanizeAuditEvent(eventType);
        final String summary = buildAuditSummary(rawDetail, clientIp, userAgent);
        final String targetRef = extractAuditTarget(rawDetail, auditId);

        return new ActivityEntry(
                "audit:" + auditId,
                auditId,
                "AUDIT",
                category,
                eventType,
                title,
                summary,
                targetRef,
                outcome,
                observedAt,
                details);
    }

    // -------------------------------------------------------------------------
    // Source 2: Operation journal (der.operation_journal)
    // -------------------------------------------------------------------------

    private List<ActivityEntry> loadJournalEntries(final UUID userId, final int limit) {
        try {
            return jdbc.query(
                    "SELECT operation_id::text AS operation_id, entity_type, entity_ref, "
                            + "payload_json::text AS payload_json, state, attempt_count, "
                            + "last_error, created_at, updated_at "
                            + "FROM der.operation_journal "
                            + "WHERE submitted_by = ? "
                            + "ORDER BY created_at DESC LIMIT ?",
                    this::mapJournalRow,
                    userId,
                    limit);
        } catch (final RuntimeException ex) {
            return List.of();
        }
    }

    private Optional<ActivityEntry> findJournalDetail(final UUID userId,
                                                      final boolean isAdmin,
                                                      final String opIdStr) {
        final UUID opId;
        try {
            opId = UUID.fromString(opIdStr);
        } catch (final IllegalArgumentException ex) {
            return Optional.empty();
        }
        try {
            final String sql = isAdmin
                    ? "SELECT operation_id::text AS operation_id, entity_type, entity_ref, "
                            + "payload_json::text AS payload_json, state, attempt_count, "
                            + "last_error, created_at, updated_at "
                            + "FROM der.operation_journal WHERE operation_id = ?"
                    : "SELECT operation_id::text AS operation_id, entity_type, entity_ref, "
                            + "payload_json::text AS payload_json, state, attempt_count, "
                            + "last_error, created_at, updated_at "
                            + "FROM der.operation_journal WHERE operation_id = ? AND submitted_by = ?";
            final List<ActivityEntry> rows = isAdmin
                    ? jdbc.query(sql, this::mapJournalRow, opId)
                    : jdbc.query(sql, this::mapJournalRow, opId, userId);
            return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
        } catch (final RuntimeException ex) {
            return Optional.empty();
        }
    }

    private ActivityEntry mapJournalRow(final ResultSet rs, final int rowNum) throws java.sql.SQLException {
        final String opId = rs.getString("operation_id");
        final String entityType = rs.getString("entity_type");
        final String entityRef = rs.getString("entity_ref");
        final String state = rs.getString("state");
        final int attempts = rs.getInt("attempt_count");
        final String lastError = rs.getString("last_error");
        final Instant createdAt = toInstant(rs.getTimestamp("created_at"));
        final Instant updatedAt = toInstant(rs.getTimestamp("updated_at"));
        final Map<String, Object> payload = parseJsonMap(rs.getString("payload_json"));

        final String deUid = str(payload.get("dataElement"));
        final String deName = deUid != null ? lookupDisplayName("der.metadata_data_element", deUid) : null;
        final String ouUid = str(payload.get("orgUnit"));
        final String ouName = ouUid != null ? lookupDisplayName("der.metadata_organisation_unit", ouUid) : null;
        final String progUid = str(payload.get("program"));
        final String progName = progUid != null ? lookupDisplayName("der.metadata_program", progUid) : null;
        final String period = str(payload.get("period"));
        final String value = str(payload.get("value"));

        final List<String> summaryBits = new ArrayList<>();
        if (deName != null) {
            summaryBits.add(deName);
        } else if (progName != null) {
            summaryBits.add(progName);
        } else if (entityRef != null && !entityRef.isBlank()) {
            summaryBits.add(entityRef);
        }
        if (period != null) {
            summaryBits.add("Period " + period);
        }
        if (value != null) {
            summaryBits.add("Value " + value);
        }
        if (ouName != null) {
            summaryBits.add(ouName);
        }

        final Map<String, Object> details = new LinkedHashMap<>();
        details.put("operationId", opId);
        details.put("entityType", entityType);
        details.put("entityRef", entityRef);
        details.put("syncState", state);
        details.put("attempts", attempts);
        if (lastError != null && !lastError.isBlank()) {
            details.put("lastError", lastError);
        }
        if (deName != null) {
            details.put("dataElementName", deName);
        }
        if (progName != null) {
            details.put("programName", progName);
        }
        if (ouName != null) {
            details.put("organisationUnit", ouName);
        }
        details.put("updatedAt", updatedAt.toString());
        for (final Map.Entry<String, Object> e : payload.entrySet()) {
            if (!isSensitiveKey(e.getKey()) && e.getValue() != null) {
                details.putIfAbsent(e.getKey(), e.getValue());
            }
        }

        return new ActivityEntry(
                "journal:" + opId,
                0L,
                "JOURNAL",
                "Data capture",
                entityType + "_SUBMITTED",
                humanizeJournalEntity(entityType),
                String.join(" · ", summaryBits),
                entityRef == null ? opId : entityRef,
                mapJournalOutcome(state),
                createdAt,
                details);
    }

    // -------------------------------------------------------------------------
    // Source 3: Distributed workflow runs (der.capture_workflow_run)
    // -------------------------------------------------------------------------

    private List<ActivityEntry> loadWorkflowEntries(final UUID userId, final int limit) {
        try {
            return jdbc.query(
                    "SELECT r.run_id::text AS run_id, r.workflow_id::text AS workflow_id, "
                            + "w.display_name AS workflow_name, r.workflow_version, "
                            + "r.business_key, r.state, r.created_at, r.updated_at "
                            + "FROM der.capture_workflow_run r "
                            + "LEFT JOIN der.capture_workflow w ON w.workflow_id = r.workflow_id "
                            + "WHERE r.created_by = ? "
                            + "ORDER BY r.updated_at DESC LIMIT ?",
                    this::mapWorkflowRow,
                    userId,
                    limit);
        } catch (final RuntimeException ex) {
            return List.of();
        }
    }

    private Optional<ActivityEntry> findWorkflowDetail(final UUID userId,
                                                       final boolean isAdmin,
                                                       final String runIdStr) {
        final UUID runId;
        try {
            runId = UUID.fromString(runIdStr);
        } catch (final IllegalArgumentException ex) {
            return Optional.empty();
        }
        try {
            final String base = "SELECT r.run_id::text AS run_id, r.workflow_id::text AS workflow_id, "
                    + "w.display_name AS workflow_name, r.workflow_version, "
                    + "r.business_key, r.state, r.created_at, r.updated_at "
                    + "FROM der.capture_workflow_run r "
                    + "LEFT JOIN der.capture_workflow w ON w.workflow_id = r.workflow_id "
                    + "WHERE r.run_id = ?";
            final List<ActivityEntry> rows = isAdmin
                    ? jdbc.query(base, this::mapWorkflowRow, runId)
                    : jdbc.query(base + " AND r.created_by = ?", this::mapWorkflowRow, runId, userId);
            return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
        } catch (final RuntimeException ex) {
            return Optional.empty();
        }
    }

    private ActivityEntry mapWorkflowRow(final ResultSet rs, final int rowNum) throws java.sql.SQLException {
        final String runId = rs.getString("run_id");
        final String wfId = rs.getString("workflow_id");
        final String wfName = rs.getString("workflow_name");
        final int version = rs.getInt("workflow_version");
        final String businessKey = rs.getString("business_key");
        final String state = rs.getString("state");
        final Instant createdAt = toInstant(rs.getTimestamp("created_at"));
        final Instant updatedAt = toInstant(rs.getTimestamp("updated_at"));

        final Map<String, Object> details = new LinkedHashMap<>();
        details.put("runId", runId);
        details.put("workflowId", wfId);
        if (wfName != null) {
            details.put("workflowName", wfName);
        }
        details.put("workflowVersion", version);
        details.put("businessKey", businessKey);
        details.put("state", state);
        details.put("createdAt", createdAt.toString());
        details.put("updatedAt", updatedAt.toString());

        final String title = wfName != null && !wfName.isBlank()
                ? "Workflow: " + wfName : "Workflow run";
        final String summary = "Case " + businessKey + " · v" + version;
        return new ActivityEntry(
                "workflow:" + runId,
                0L,
                "WORKFLOW",
                "Workflow",
                "WORKFLOW_RUN_" + state,
                title,
                summary,
                businessKey,
                state,
                updatedAt,
                details);
    }

    // -------------------------------------------------------------------------
    // Source 4: Tracker events (der.edge_tracker_event)
    // -------------------------------------------------------------------------

    private List<ActivityEntry> loadTrackerEventEntries(final UUID userId, final int limit) {
        try {
            return jdbc.query(
                    "SELECT event_uid, enrollment_uid, program_uid, program_stage_uid, "
                            + "org_unit_uid, status, occurred_date::text AS occurred_date, "
                            + "data_values::text AS data_values, created_at, updated_at "
                            + "FROM der.edge_tracker_event "
                            + "WHERE created_by = ? "
                            + "ORDER BY updated_at DESC LIMIT ?",
                    this::mapTrackerEventRow,
                    userId,
                    limit);
        } catch (final RuntimeException ex) {
            return List.of();
        }
    }

    private Optional<ActivityEntry> findTrackerEventDetail(final UUID userId,
                                                           final boolean isAdmin,
                                                           final String eventUid) {
        try {
            final String base = "SELECT event_uid, enrollment_uid, program_uid, program_stage_uid, "
                    + "org_unit_uid, status, occurred_date::text AS occurred_date, "
                    + "data_values::text AS data_values, created_at, updated_at "
                    + "FROM der.edge_tracker_event WHERE event_uid = ?";
            final List<ActivityEntry> rows = isAdmin
                    ? jdbc.query(base, this::mapTrackerEventRow, eventUid)
                    : jdbc.query(base + " AND created_by = ?", this::mapTrackerEventRow, eventUid, userId);
            return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
        } catch (final RuntimeException ex) {
            return Optional.empty();
        }
    }

    private ActivityEntry mapTrackerEventRow(final ResultSet rs, final int rowNum) throws java.sql.SQLException {
        final String eventUid = rs.getString("event_uid");
        final String enrollmentUid = rs.getString("enrollment_uid");
        final String programUid = rs.getString("program_uid");
        final String stageUid = rs.getString("program_stage_uid");
        final String ouUid = rs.getString("org_unit_uid");
        final String status = rs.getString("status");
        final String occurredDate = rs.getString("occurred_date");
        final Instant updatedAt = toInstant(rs.getTimestamp("updated_at"));
        final Map<String, Object> dataValues = parseJsonMap(rs.getString("data_values"));

        final String progName = lookupDisplayName("der.metadata_program", programUid);
        final String ouName = lookupDisplayName("der.metadata_organisation_unit", ouUid);

        final Map<String, Object> details = new LinkedHashMap<>();
        details.put("eventUid", eventUid);
        if (enrollmentUid != null) {
            details.put("enrollmentUid", enrollmentUid);
        }
        details.put("programUid", programUid);
        if (progName != null) {
            details.put("programName", progName);
        }
        details.put("programStageUid", stageUid);
        details.put("orgUnitUid", ouUid);
        if (ouName != null) {
            details.put("organisationUnit", ouName);
        }
        details.put("occurredDate", occurredDate);
        details.put("status", status);
        details.put("fieldCount", dataValues.size());
        if (!dataValues.isEmpty()) {
            details.put("dataValues", dataValues);
        }

        final String summary = (progName != null ? progName : programUid)
                + " · " + occurredDate
                + (ouName != null ? " · " + ouName : "");
        return new ActivityEntry(
                "event:" + eventUid,
                0L,
                "TRACKER",
                "Tracker",
                "TRACKER_EVENT_" + status,
                "Tracker event recorded",
                summary,
                eventUid,
                status,
                updatedAt,
                details);
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private String lookupDisplayName(final String table, final String uid) {
        if (uid == null || uid.isBlank()) {
            return null;
        }
        try {
            final List<String> rows = jdbc.queryForList(
                    "SELECT display_name FROM " + table + " WHERE dhis2_uid = ? LIMIT 1",
                    String.class, uid);
            return rows.isEmpty() ? null : rows.get(0);
        } catch (final RuntimeException ex) {
            return null;
        }
    }

    private static Instant toInstant(final Timestamp ts) {
        return ts == null ? Instant.EPOCH : ts.toInstant();
    }

    private static String safeString(final ResultSet rs, final String col) {
        try {
            return rs.getString(col);
        } catch (final java.sql.SQLException ex) {
            return null;
        }
    }

    private static Map<String, Object> parseJsonMap(final String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            final Map<String, Object> parsed = MAPPER.readValue(json, MAP_TYPE);
            return parsed == null ? Map.of() : parsed;
        } catch (final Exception ex) {
            return Map.of();
        }
    }

    private static String str(final Object v) {
        if (v == null) {
            return null;
        }
        final String s = v.toString().trim();
        return s.isEmpty() ? null : s;
    }

    private static boolean isSensitiveKey(final String key) {
        final String lower = key.toLowerCase(Locale.ROOT);
        return lower.contains("password") || lower.contains("secret") || lower.contains("token");
    }

    private static String classifyAuditCategory(final String eventType) {
        final String up = eventType.toUpperCase(Locale.ROOT);
        if (up.contains("APP") || up.contains("WORKFLOW")) {
            return "Apps";
        }
        if (up.contains("DATA") || up.contains("METADATA") || up.contains("SYNC")) {
            return "Data & sync";
        }
        if (up.contains("SIGN_") || up.contains("PASSWORD") || up.contains("SESSION")) {
            return "Account";
        }
        if (up.contains("DEVICE") || up.contains("PEER") || up.contains("NETWORK")) {
            return "Device & network";
        }
        return "Security";
    }

    private static String humanizeAuditEvent(final String eventType) {
        return switch (eventType.toUpperCase(Locale.ROOT)) {
            case "SIGN_IN_SUCCESS" -> "Signed in to DER Client";
            case "SIGN_IN_FAILURE", "SIGN_IN_DENIED" -> "Sign-in attempt denied";
            case "SIGN_OUT" -> "Signed out";
            case "PASSWORD_CHANGED" -> "Password updated";
            case "USER_CREATED" -> "User account created";
            case "WORKFLOW_APP_LAUNCHED" -> "Launched app workspace";
            case "DEVICE_ENROLLED" -> "Device enrolled";
            case "DEVICE_APPROVED" -> "Device approved";
            case "METADATA_IMPORT", "METADATA_SYNC" -> "Metadata synchronised";
            default -> {
                final String[] parts = eventType.toLowerCase(Locale.ROOT).split("_");
                final StringBuilder sb = new StringBuilder();
                for (int i = 0; i < parts.length; i++) {
                    if (parts[i].isEmpty()) {
                        continue;
                    }
                    if (sb.length() > 0) {
                        sb.append(' ');
                    }
                    if (i == 0) {
                        sb.append(Character.toUpperCase(parts[i].charAt(0))).append(parts[i].substring(1));
                    } else {
                        sb.append(parts[i]);
                    }
                }
                yield sb.toString();
            }
        };
    }

    private static String humanizeJournalEntity(final String entityType) {
        return switch (entityType.toUpperCase(Locale.ROOT)) {
            case "AGGREGATE_DATA_VALUE" -> "Aggregate data submitted";
            case "EVENT" -> "Event captured";
            case "TRACKED_ENTITY" -> "Tracked entity registered";
            case "ENROLLMENT" -> "Program enrollment created";
            case "PROGRAM_STAGE_EVENT" -> "Tracker stage event saved";
            default -> "Data record submitted";
        };
    }

    private static String mapJournalOutcome(final String state) {
        return switch (state.toUpperCase(Locale.ROOT)) {
            case "CENTRAL_ACCEPTED" -> "SYNCED";
            case "CENTRAL_REJECTED" -> "REJECTED";
            case "CONFLICT_REVIEW" -> "REVIEW";
            case "PENDING", "IN_FLIGHT", "RETRYABLE", "UNKNOWN_OUTCOME" -> "PENDING";
            default -> state;
        };
    }

    private static String buildAuditSummary(final Map<String, Object> detail,
                                            final String clientIp,
                                            final String userAgent) {
        final List<String> bits = new ArrayList<>();
        final String appKey = str(detail.get("appKey"));
        if (appKey != null) {
            bits.add("App: " + appKey);
        }
        final String resource = str(detail.get("resource"));
        if (resource != null) {
            bits.add(resource);
        }
        final String reason = str(detail.get("reason"));
        if (reason != null) {
            bits.add(reason);
        }
        if (clientIp != null && !clientIp.isBlank()) {
            bits.add("IP " + clientIp);
        }
        if (userAgent != null && !userAgent.isBlank()) {
            bits.add(summarizeUserAgent(userAgent));
        }
        return bits.isEmpty() ? "Edge session action" : String.join(" · ", bits);
    }

    private static String extractAuditTarget(final Map<String, Object> detail, final long auditId) {
        for (final String k : List.of("appKey", "resource", "entityRef", "deviceId", "username")) {
            final String v = str(detail.get(k));
            if (v != null) {
                return v;
            }
        }
        return "#" + auditId;
    }

    private static String summarizeUserAgent(final String ua) {
        if (ua.contains("Edg/")) {
            return "Edge";
        }
        if (ua.contains("Chrome/") && !ua.contains("Chromium/")) {
            return "Chrome";
        }
        if (ua.contains("Firefox/")) {
            return "Firefox";
        }
        if (ua.contains("Safari/") && !ua.contains("Chrome/")) {
            return "Safari";
        }
        if (ua.contains("Android")) {
            return "Android";
        }
        return ua.length() > 36 ? ua.substring(0, 36) + "…" : ua;
    }

    /** Row rendered on DC-04 Recent work and its detail page. */
    public record ActivityEntry(
            String id,
            long auditId,
            String source,
            String category,
            String eventType,
            String title,
            String summary,
            String targetRef,
            String outcome,
            Instant observedAt,
            Map<String, Object> details) {

        public ActivityEntry {
            if (eventType == null || outcome == null || observedAt == null) {
                throw new IllegalArgumentException("eventType/outcome/observedAt must not be null");
            }
            id = (id == null || id.isBlank()) ? ("audit:" + auditId) : id;
            source = (source == null || source.isBlank()) ? "AUDIT" : source;
            category = (category == null || category.isBlank()) ? classifyAuditCategory(eventType) : category;
            title = (title == null || title.isBlank()) ? humanizeAuditEvent(eventType) : title;
            summary = summary == null ? "" : summary;
            targetRef = targetRef == null ? "" : targetRef;
            details = details == null ? Map.of() : Map.copyOf(details);
        }

        /** Backward-compatible 4-arg constructor for existing tests. */
        public ActivityEntry(final long auditId, final String eventType,
                             final String outcome, final Instant observedAt) {
            this("audit:" + auditId, auditId, "AUDIT",
                    eventType == null ? "" : classifyAuditCategory(eventType),
                    eventType,
                    eventType == null ? "" : humanizeAuditEvent(eventType),
                    "",
                    "#" + auditId,
                    outcome, observedAt, Map.of());
        }
    }
}
