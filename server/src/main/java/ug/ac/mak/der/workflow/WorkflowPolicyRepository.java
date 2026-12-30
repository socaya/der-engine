package ug.ac.mak.der.workflow;

import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * Persistence for V145 workflow policy metadata ({@code enforcement_mode},
 * {@code sync_policy}, {@code target_app_key}, {@code scope_reads}),
 * session-to-device binding ({@code der.edge_session.device_id}), and
 * the {@code der.workflow_handover} queue ledger.
 */
@Repository
public class WorkflowPolicyRepository {

    public enum EnforcementMode { STRICT, ADVISORY, OPEN }

    public enum SyncPolicy { IMMEDIATE, ON_RUN_COMPLETE, ON_APPROVAL }

    public record WorkflowPolicy(
            UUID workflowId,
            EnforcementMode enforcementMode,
            SyncPolicy syncPolicy,
            String targetAppKey,
            boolean scopeReads) {

        public static WorkflowPolicy defaultsFor(final UUID workflowId, final boolean requiresApproval) {
            return new WorkflowPolicy(
                    workflowId,
                    EnforcementMode.ADVISORY,
                    requiresApproval ? SyncPolicy.ON_APPROVAL : SyncPolicy.IMMEDIATE,
                    null,
                    false);
        }
    }

    public record HandoverEntry(
            UUID handoverId,
            UUID workflowId,
            UUID runId,
            UUID stepId,
            int stepOrdinal,
            String stepName,
            String workflowName,
            String businessKey,
            String subjectLabel,
            String dataDomain,
            String targetAppKey,
            String deepLinkUrl,
            UUID fromUserId,
            UUID fromDeviceId,
            UUID toDeviceId,
            String toRole,
            String transport,
            String status,
            String note,
            Instant createdAt,
            Instant updatedAt) {

        /** Backward-compatible 20-arg constructor defaulting dataDomain to TRACKER. */
        public HandoverEntry(
                final UUID handoverId, final UUID workflowId, final UUID runId,
                final UUID stepId, final int stepOrdinal, final String stepName,
                final String workflowName, final String businessKey,
                final String subjectLabel, final String targetAppKey,
                final String deepLinkUrl, final UUID fromUserId,
                final UUID fromDeviceId, final UUID toDeviceId,
                final String toRole, final String transport,
                final String status, final String note,
                final Instant createdAt, final Instant updatedAt) {
            this(handoverId, workflowId, runId, stepId, stepOrdinal, stepName,
                    workflowName, businessKey, subjectLabel, "TRACKER", targetAppKey,
                    deepLinkUrl, fromUserId, fromDeviceId, toDeviceId, toRole,
                    transport, status, note, createdAt, updatedAt);
        }
    }

    private final JdbcTemplate jdbc;

    public WorkflowPolicyRepository(final JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    public WorkflowPolicy findPolicy(final UUID workflowId, final boolean requiresApproval) {
        if (workflowId == null) {
            return WorkflowPolicy.defaultsFor(null, requiresApproval);
        }
        try {
            return jdbc.queryForObject(
                    "SELECT workflow_id, enforcement_mode, sync_policy, target_app_key, scope_reads "
                            + "FROM der.capture_workflow WHERE workflow_id = ?",
                    (rs, i) -> new WorkflowPolicy(
                            rs.getObject("workflow_id", UUID.class),
                            parseEnforcement(rs.getString("enforcement_mode")),
                            parseSyncPolicy(rs.getString("sync_policy"), requiresApproval),
                            rs.getString("target_app_key"),
                            rs.getBoolean("scope_reads")),
                    workflowId);
        } catch (final RuntimeException ex) {
            return WorkflowPolicy.defaultsFor(workflowId, requiresApproval);
        }
    }

    public void savePolicy(final WorkflowPolicy policy) {
        Objects.requireNonNull(policy, "policy");
        jdbc.update(
                "UPDATE der.capture_workflow "
                        + "SET enforcement_mode = ?, sync_policy = ?, target_app_key = ?, "
                        + "    scope_reads = ?, updated_at = now() "
                        + "WHERE workflow_id = ?",
                policy.enforcementMode().name(),
                policy.syncPolicy().name(),
                policy.targetAppKey(),
                policy.scopeReads(),
                policy.workflowId());
    }

    public void bindSessionDevice(final UUID sessionId, final UUID deviceId) {
        if (sessionId == null || deviceId == null) {
            return;
        }
        try {
            jdbc.update(
                    "UPDATE der.edge_session SET device_id = ? "
                            + "WHERE session_id = ? AND (device_id IS NULL OR device_id <> ?)",
                    deviceId, sessionId, deviceId);
        } catch (final RuntimeException ignored) { }
    }

    public Optional<UUID> findSessionDevice(final UUID sessionId) {
        if (sessionId == null) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(jdbc.queryForObject(
                    "SELECT device_id FROM der.edge_session WHERE session_id = ?",
                    UUID.class, sessionId));
        } catch (final EmptyResultDataAccessException ex) {
            return Optional.empty();
        } catch (final RuntimeException ex) {
            return Optional.empty();
        }
    }

    public void upsertHandover(final HandoverEntry entry) {
        Objects.requireNonNull(entry, "entry");
        final String domain = normalizeDomain(entry.dataDomain());
        jdbc.update(
                "INSERT INTO der.workflow_handover "
                        + "(handover_id, workflow_id, run_id, step_id, step_ordinal, step_name, "
                        + " workflow_name, business_key, subject_label, data_domain, target_app_key, deep_link_url, "
                        + " from_user_id, from_device_id, to_device_id, to_role, transport, status, note, "
                        + " created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                        + "ON CONFLICT (run_id, step_id) DO UPDATE SET "
                        + "  subject_label = EXCLUDED.subject_label, "
                        + "  data_domain = EXCLUDED.data_domain, "
                        + "  target_app_key = EXCLUDED.target_app_key, "
                        + "  deep_link_url = EXCLUDED.deep_link_url, "
                        + "  from_user_id = COALESCE(EXCLUDED.from_user_id, der.workflow_handover.from_user_id), "
                        + "  from_device_id = COALESCE(EXCLUDED.from_device_id, der.workflow_handover.from_device_id), "
                        + "  to_device_id = EXCLUDED.to_device_id, "
                        + "  to_role = EXCLUDED.to_role, "
                        + "  transport = EXCLUDED.transport, "
                        + "  status = EXCLUDED.status, "
                        + "  note = COALESCE(EXCLUDED.note, der.workflow_handover.note), "
                        + "  updated_at = now()",
                entry.handoverId(), entry.workflowId(), entry.runId(), entry.stepId(),
                entry.stepOrdinal(), entry.stepName(), entry.workflowName(),
                entry.businessKey(), entry.subjectLabel(), domain, entry.targetAppKey(),
                entry.deepLinkUrl(), entry.fromUserId(), entry.fromDeviceId(),
                entry.toDeviceId(), entry.toRole(), entry.transport(), entry.status(),
                entry.note(),
                Timestamp.from(entry.createdAt() == null ? Instant.now() : entry.createdAt()),
                Timestamp.from(entry.updatedAt() == null ? Instant.now() : entry.updatedAt()));
    }

    public int markStepCompleted(final UUID runId, final UUID stepId) {
        return jdbc.update(
                "UPDATE der.workflow_handover SET status = 'COMPLETED', updated_at = now() "
                        + "WHERE run_id = ? AND step_id = ? AND status <> 'COMPLETED'",
                runId, stepId);
    }

    public int markHandoverStatus(final UUID handoverId, final String status, final String note) {
        return jdbc.update(
                "UPDATE der.workflow_handover SET status = ?, note = COALESCE(?, note), updated_at = now() "
                        + "WHERE handover_id = ?",
                status, note, handoverId);
    }

    public List<HandoverEntry> findIncoming(final UUID deviceId,
                                            final Set<String> roles,
                                            final boolean isAdmin,
                                            final int limit) {
        return findIncoming(deviceId, roles, isAdmin, null, limit);
    }

    /**
     * Lists active incoming handovers (PENDING / DELIVERED / OPENED) addressed to
     * either the caller's enrolled device OR any of the caller's DER roles,
     * optionally scoped to a data domain ({@code AGGREGATE}, {@code EVENT}, {@code TRACKER}).
     */
    public List<HandoverEntry> findIncoming(final UUID deviceId,
                                            final Set<String> roles,
                                            final boolean isAdmin,
                                            final String dataDomain,
                                            final int limit) {
        final int cap = Math.max(1, Math.min(limit, 200));
        final StringBuilder sql = new StringBuilder(
                "SELECT * FROM der.workflow_handover "
                        + "WHERE status IN ('PENDING', 'DELIVERED', 'OPENED')");
        final List<Object> params = new ArrayList<>();
        final String cleanDomain = parseOptionalDomain(dataDomain);
        if (cleanDomain != null) {
            sql.append(" AND data_domain = ?");
            params.add(cleanDomain);
        }
        if (!isAdmin) {
            sql.append(" AND (");
            boolean added = false;
            if (deviceId != null) {
                sql.append("to_device_id = ?");
                params.add(deviceId);
                added = true;
            }
            if (roles != null && !roles.isEmpty()) {
                if (added) {
                    sql.append(" OR ");
                }
                sql.append("(to_device_id IS NULL AND to_role IN (");
                int idx = 0;
                for (final String r : roles) {
                    if (idx++ > 0) {
                        sql.append(',');
                    }
                    sql.append('?');
                    params.add(r);
                }
                sql.append("))");
                added = true;
            }
            if (!added) {
                sql.append("to_device_id IS NULL");
            }
            sql.append(")");
        }
        sql.append(" ORDER BY updated_at DESC LIMIT ?");
        params.add(cap);
        return jdbc.query(sql.toString(), HANDOVER_MAPPER, params.toArray());
    }

    public List<HandoverEntry> findTracking(final UUID userId, final UUID deviceId, final int limit) {
        return findTracking(userId, deviceId, null, limit);
    }

    /** Lists handovers initiated by this user or device for live tracking, optionally scoped by domain. */
    public List<HandoverEntry> findTracking(final UUID userId,
                                            final UUID deviceId,
                                            final String dataDomain,
                                            final int limit) {
        final int cap = Math.max(1, Math.min(limit, 200));
        final StringBuilder sql = new StringBuilder("SELECT * FROM der.workflow_handover WHERE 1=1");
        final List<Object> params = new ArrayList<>();
        final String cleanDomain = parseOptionalDomain(dataDomain);
        if (cleanDomain != null) {
            sql.append(" AND data_domain = ?");
            params.add(cleanDomain);
        }
        if (userId != null && deviceId != null) {
            sql.append(" AND (from_user_id = ? OR from_device_id = ? OR to_device_id = ?)");
            params.add(userId);
            params.add(deviceId);
            params.add(deviceId);
        } else if (userId != null) {
            sql.append(" AND from_user_id = ?");
            params.add(userId);
        } else if (deviceId != null) {
            sql.append(" AND (from_device_id = ? OR to_device_id = ?)");
            params.add(deviceId);
            params.add(deviceId);
        }
        sql.append(" ORDER BY updated_at DESC LIMIT ?");
        params.add(cap);
        return jdbc.query(sql.toString(), HANDOVER_MAPPER, params.toArray());
    }

    /** Lists runs currently held in AWAITING for supervisor sign-off. */
    public List<Map<String, Object>> findPendingApprovals(final int limit) {
        final int cap = Math.max(1, Math.min(limit, 200));
        return jdbc.query(
                "SELECT r.run_id, r.workflow_id, w.display_name AS workflow_name, "
                        + "r.business_key, r.state, r.created_at, r.updated_at, "
                        + "w.bound_metadata_kind, w.bound_metadata_id, w.target_app_key "
                        + "FROM der.capture_workflow_run r "
                        + "JOIN der.capture_workflow w ON w.workflow_id = r.workflow_id "
                        + "WHERE r.state = 'AWAITING' "
                        + "  AND (w.requires_approval = TRUE OR w.sync_policy = 'ON_APPROVAL') "
                        + "ORDER BY r.updated_at DESC LIMIT ?",
                (rs, i) -> {
                    final java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
                    m.put("runId", rs.getString("run_id"));
                    m.put("workflowId", rs.getString("workflow_id"));
                    m.put("workflowName", rs.getString("workflow_name"));
                    m.put("businessKey", rs.getString("business_key"));
                    m.put("state", rs.getString("state"));
                    m.put("boundMetadataKind", rs.getString("bound_metadata_kind"));
                    m.put("boundMetadataId", rs.getString("bound_metadata_id"));
                    m.put("targetAppKey", rs.getString("target_app_key"));
                    final Timestamp st = rs.getTimestamp("created_at");
                    final Timestamp ut = rs.getTimestamp("updated_at");
                    m.put("startedAt", st == null ? null : st.toInstant().toString());
                    m.put("updatedAt", ut == null ? null : ut.toInstant().toString());
                    return m;
                },
                cap);
    }

    /** Releases journal rows held for a workflow run once the run completes or is approved. */
    public int releaseHeldJournalEntries(final UUID runId) {
        if (runId == null) {
            return 0;
        }
        try {
            return jdbc.update(
                    "UPDATE der.operation_journal "
                            + "SET status = 'PENDING', next_attempt_at = now() "
                            + "WHERE status IN ('AWAITING_WORKFLOW', 'PENDING_APPROVAL') "
                            + "  AND payload_json::text LIKE ?",
                    "%" + runId + "%");
        } catch (final RuntimeException ex) {
            return 0;
        }
    }

    public static EnforcementMode parseEnforcement(final String raw) {
        if (raw == null || raw.isBlank()) {
            return EnforcementMode.ADVISORY;
        }
        try {
            return EnforcementMode.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (final IllegalArgumentException ex) {
            return EnforcementMode.ADVISORY;
        }
    }

    public static SyncPolicy parseSyncPolicy(final String raw, final boolean requiresApproval) {
        if (raw == null || raw.isBlank()) {
            return requiresApproval ? SyncPolicy.ON_APPROVAL : SyncPolicy.IMMEDIATE;
        }
        try {
            return SyncPolicy.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (final IllegalArgumentException ex) {
            return requiresApproval ? SyncPolicy.ON_APPROVAL : SyncPolicy.IMMEDIATE;
        }
    }

    public static String normalizeDomain(final String raw) {
        final String parsed = parseOptionalDomain(raw);
        return parsed == null ? "TRACKER" : parsed;
    }

    public static String parseOptionalDomain(final String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        final String u = raw.trim().toUpperCase(Locale.ROOT);
        if ("AGGREGATE".equals(u) || "AGGREGATES".equals(u) || "DATA_SET".equals(u)) {
            return "AGGREGATE";
        }
        if ("EVENT".equals(u) || "EVENTS".equals(u)) {
            return "EVENT";
        }
        if ("TRACKER".equals(u) || "PROGRAM".equals(u)) {
            return "TRACKER";
        }
        return null;
    }

    private static final RowMapper<HandoverEntry> HANDOVER_MAPPER = (final ResultSet rs, final int i) -> {
        final Timestamp ct = rs.getTimestamp("created_at");
        final Timestamp ut = rs.getTimestamp("updated_at");
        String domain = "TRACKER";
        try {
            final String d = rs.getString("data_domain");
            if (d != null && !d.isBlank()) {
                domain = d;
            }
        } catch (final java.sql.SQLException ignored) { }
        return new HandoverEntry(
                rs.getObject("handover_id", UUID.class),
                rs.getObject("workflow_id", UUID.class),
                rs.getObject("run_id", UUID.class),
                rs.getObject("step_id", UUID.class),
                rs.getInt("step_ordinal"),
                rs.getString("step_name"),
                rs.getString("workflow_name"),
                rs.getString("business_key"),
                rs.getString("subject_label"),
                domain,
                rs.getString("target_app_key"),
                rs.getString("deep_link_url"),
                rs.getObject("from_user_id", UUID.class),
                rs.getObject("from_device_id", UUID.class),
                rs.getObject("to_device_id", UUID.class),
                rs.getString("to_role"),
                rs.getString("transport"),
                rs.getString("status"),
                rs.getString("note"),
                ct == null ? null : ct.toInstant(),
                ut == null ? null : ut.toInstant());
    };
}
