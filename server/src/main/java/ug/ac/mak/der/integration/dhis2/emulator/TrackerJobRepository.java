package ug.ac.mak.der.integration.dhis2.emulator;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * JDBC layer over {@code der.tracker_job} (V123). Stores one row per
 * async tracker-import call so DHIS2 clients can poll the ImportSummary
 * via {@code /api/tracker/jobs/{id}}.
 */
@Repository
public class TrackerJobRepository {

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public TrackerJobRepository(final JdbcTemplate jdbc, final ObjectMapper json) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.json = Objects.requireNonNull(json, "json");
    }

    public UUID insertRunning(final UUID userId) {
        final UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO der.tracker_job "
                        + "(job_id, status, user_id, created_at, summary_json) "
                        + "VALUES (?, 'RUNNING', ?, now(), '{}'::jsonb)",
                id, userId);
        return id;
    }

    /* ──────────────────────────────────────────────────────────────
     * Gap-#4 — persistent-queue operations. QUEUED rows carry the
     * raw bundle; the worker claims one at a time with an atomic
     * SKIP LOCKED to avoid double-dispatch under a multi-instance
     * DER (future), updates progress as it goes, and transitions to
     * COMPLETED / FAILED / CANCELLED when done.
     * ────────────────────────────────────────────────────────────── */

    public UUID enqueue(final UUID userId, final String payloadJson,
                          final String strategy, final String clientIp,
                          final String userAgent) {
        final UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO der.tracker_job "
                        + "(job_id, status, user_id, created_at, "
                        + "summary_json, payload_json, strategy, "
                        + "client_ip, user_agent) "
                        + "VALUES (?, 'QUEUED', ?, now(), '{}'::jsonb, "
                        + "?::jsonb, ?, ?, ?)",
                id, userId,
                payloadJson == null ? "{}" : payloadJson,
                strategy == null ? "CREATE_AND_UPDATE" : strategy,
                clientIp, userAgent);
        return id;
    }

    /** Atomically claim the oldest QUEUED job. Uses SELECT ... FOR
     *  UPDATE SKIP LOCKED so a future multi-instance DER won't
     *  double-dispatch the same row. Returns empty when the queue
     *  is drained. The row is flipped to RUNNING + started_at = now
     *  in the same transaction. */
    public Optional<ClaimedJob> claimNext() {
        /* Concurrent-safe queue pop via SKIP LOCKED. The subquery
         * picks one QUEUED row (oldest first); the outer UPDATE
         * flips it to RUNNING and returns the payload for the
         * worker. No row → RETURNING is empty. */
        final var rows = jdbc.query(
                "UPDATE der.tracker_job "
                        + "SET status = 'RUNNING', started_at = now() "
                        + "WHERE job_id = ( "
                        + "    SELECT job_id FROM der.tracker_job "
                        + "    WHERE status = 'QUEUED' "
                        + "    ORDER BY created_at ASC "
                        + "    FOR UPDATE SKIP LOCKED LIMIT 1 "
                        + ") "
                        + "RETURNING job_id, user_id, payload_json::text, "
                        + "strategy, client_ip, user_agent",
                (rs, n) -> new ClaimedJob(
                        (UUID) rs.getObject(1),
                        (UUID) rs.getObject(2),
                        rs.getString(3),
                        rs.getString(4),
                        rs.getString(5),
                        rs.getString(6)));
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    public void updateProgress(final UUID jobId, final Map<String, Object> progress) {
        if (jobId == null) {
            return;
        }
        final String payload = serialise(progress);
        jdbc.update(
                "UPDATE der.tracker_job "
                        + "SET progress_json = ?::jsonb "
                        + "WHERE job_id = ? AND status = 'RUNNING'",
                payload, jobId);
    }

    /** Cancel a QUEUED or RUNNING job. QUEUED rows flip directly to
     *  CANCELLED and never run; RUNNING rows get a cancellation
     *  marker — the worker checks {@link #isCancelled} at object-
     *  type boundaries and aborts cleanly. Returns true iff a row
     *  was transitioned. */
    public boolean markCancelled(final UUID jobId) {
        if (jobId == null) {
            return false;
        }
        final int n = jdbc.update(
                "UPDATE der.tracker_job "
                        + "SET status = 'CANCELLED', cancelled_at = now() "
                        + "WHERE job_id = ? AND status IN ('QUEUED', 'RUNNING')",
                jobId);
        return n > 0;
    }

    public boolean isCancelled(final UUID jobId) {
        if (jobId == null) {
            return false;
        }
        final Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM der.tracker_job "
                        + "WHERE job_id = ? AND status = 'CANCELLED'",
                Integer.class, jobId);
        return n != null && n > 0;
    }

    /** Row shape returned by {@link #claimNext}. payload_json is the
     *  raw JSON string the controller handed to {@link #enqueue}.
     *  strategy is {@code CREATE_AND_UPDATE} (default) or
     *  {@code DELETE} per the ?importStrategy= query param. */
    public record ClaimedJob(UUID jobId, UUID userId,
                                String payloadJson, String strategy,
                                String clientIp, String userAgent) { }

    public void markCompleted(final UUID jobId, final Map<String, Object> summary) {
        Objects.requireNonNull(jobId, "jobId");
        final String payload = serialise(summary);
        jdbc.update(
                "UPDATE der.tracker_job SET "
                        + "status = 'COMPLETED', completed_at = now(), "
                        + "summary_json = ?::jsonb "
                        + "WHERE job_id = ?",
                payload, jobId);
    }

    public void markFailed(final UUID jobId, final String error) {
        Objects.requireNonNull(jobId, "jobId");
        jdbc.update(
                "UPDATE der.tracker_job SET "
                        + "status = 'FAILED', completed_at = now(), "
                        + "error_message = ? "
                        + "WHERE job_id = ?",
                error == null ? "" : error, jobId);
    }

    /**
     * DER-APPS-DHIS2-001 Phase 5e retention — drop terminal
     * (COMPLETED / FAILED) {@code tracker_job} rows older than
     * {@code days} days. RUNNING rows are preserved so an admin who
     * reboots DER mid-import can still trace what happened. Caller
     * guards the retention window ≥ 1 day.
     */
    public int pruneOlderThan(final int days) {
        final int clamped = Math.max(1, days);
        return jdbc.update(
                "DELETE FROM der.tracker_job "
                        + "WHERE status IN ('COMPLETED', 'FAILED') "
                        + "  AND created_at < now() - (? || ' days')::interval",
                String.valueOf(clamped));
    }

    public Optional<Row> findById(final UUID jobId) {
        if (jobId == null) {
            return Optional.empty();
        }
        final var rows = jdbc.query(
                "SELECT job_id, status, user_id, created_at, completed_at, "
                        + "summary_json, error_message, "
                        + "progress_json::text "
                        + "FROM der.tracker_job WHERE job_id = ?",
                (rs, n) -> new Row(
                        (UUID) rs.getObject(1),
                        rs.getString(2),
                        (UUID) rs.getObject(3),
                        timestamp(rs.getTimestamp(4)),
                        timestamp(rs.getTimestamp(5)),
                        parse(rs.getString(6)),
                        rs.getString(7),
                        parse(rs.getString(8))),
                jobId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    private static Instant timestamp(final Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }

    private String serialise(final Map<String, Object> summary) {
        try {
            return json.writeValueAsString(summary == null ? Map.of() : summary);
        } catch (JsonProcessingException ex) {
            return "{}";
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parse(final String s) {
        if (s == null || s.isBlank()) {
            return Map.of();
        }
        try {
            return json.readValue(s, Map.class);
        } catch (JsonProcessingException ex) {
            return Map.of();
        }
    }

    public record Row(UUID jobId,
                      String status,
                      UUID userId,
                      Instant createdAt,
                      Instant completedAt,
                      Map<String, Object> summary,
                      String errorMessage,
                      Map<String, Object> progress) { }
}
