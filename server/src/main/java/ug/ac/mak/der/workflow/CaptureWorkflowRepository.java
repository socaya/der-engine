package ug.ac.mak.der.workflow;

import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * JDBC repository for the capture-workflow bundle (ADR-0018 slice A).
 * Reads + writes the full {@link CaptureWorkflow} graph.
 */
@Repository
public class CaptureWorkflowRepository {

    private final JdbcTemplate jdbc;

    public CaptureWorkflowRepository(final JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    public List<CaptureWorkflow> findAll() {
        final List<HeaderRow> headers = jdbc.query(
                "SELECT workflow_id, display_name, bound_metadata_kind, "
                        + "bound_metadata_id, enabled, version, created_at, updated_at, "
                        + "created_by, requires_approval, default_device_id "
                        + "FROM der.capture_workflow "
                        + "ORDER BY display_name ASC",
                headerMapper());
        final List<CaptureWorkflow> out = new ArrayList<>(headers.size());
        for (final HeaderRow h : headers) {
            out.add(hydrate(h));
        }
        return out;
    }

    public Optional<CaptureWorkflow> findById(final UUID workflowId) {
        if (workflowId == null) {
            return Optional.empty();
        }
        try {
            final HeaderRow h = jdbc.queryForObject(
                    "SELECT workflow_id, display_name, bound_metadata_kind, "
                            + "bound_metadata_id, enabled, version, created_at, updated_at, "
                            + "created_by, requires_approval, default_device_id "
                            + "FROM der.capture_workflow WHERE workflow_id = ?",
                    headerMapper(), workflowId);
            return Optional.of(hydrate(Objects.requireNonNull(h)));
        } catch (EmptyResultDataAccessException ex) {
            return Optional.empty();
        }
    }

    public Optional<CaptureWorkflow> findEnabledForBinding(
            final CaptureWorkflow.BindingKind kind, final String metadataId) {
        if (kind == null || metadataId == null || metadataId.isBlank()) {
            return Optional.empty();
        }
        try {
            final HeaderRow h = jdbc.queryForObject(
                    "SELECT workflow_id, display_name, bound_metadata_kind, "
                            + "bound_metadata_id, enabled, version, created_at, updated_at, "
                            + "created_by, requires_approval, default_device_id "
                            + "FROM der.capture_workflow "
                            + "WHERE enabled = TRUE AND bound_metadata_kind = ? "
                            + "  AND bound_metadata_id = ? ORDER BY version DESC LIMIT 1",
                    headerMapper(), kind.name(), metadataId);
            return Optional.of(hydrate(Objects.requireNonNull(h)));
        } catch (EmptyResultDataAccessException ex) {
            return Optional.empty();
        }
    }

    @Transactional
    public CaptureWorkflow upsert(final CaptureWorkflow w) {
        Objects.requireNonNull(w, "w");
        final int rows = jdbc.update(
                "INSERT INTO der.capture_workflow "
                        + "(workflow_id, display_name, bound_metadata_kind, bound_metadata_id, "
                        + " enabled, version, created_at, updated_at, created_by, "
                        + " requires_approval, default_device_id) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                        + "ON CONFLICT (workflow_id) DO UPDATE SET "
                        + "  display_name = EXCLUDED.display_name, "
                        + "  bound_metadata_kind = EXCLUDED.bound_metadata_kind, "
                        + "  bound_metadata_id = EXCLUDED.bound_metadata_id, "
                        + "  enabled = EXCLUDED.enabled, "
                        + "  version = EXCLUDED.version, "
                        + "  updated_at = EXCLUDED.updated_at, "
                        + "  requires_approval = EXCLUDED.requires_approval, "
                        + "  default_device_id = EXCLUDED.default_device_id",
                w.workflowId(), w.displayName(), w.boundMetadataKind().name(),
                w.boundMetadataId(), w.enabled(), w.version(),
                Timestamp.from(w.createdAt() == null ? Instant.now() : w.createdAt()),
                Timestamp.from(w.updatedAt() == null ? Instant.now() : w.updatedAt()),
                w.createdBy(), w.requiresApproval(), w.defaultDeviceId());
        jdbc.update("DELETE FROM der.capture_workflow_step WHERE workflow_id = ?",
                w.workflowId());
        for (final CaptureWorkflowStep s : w.steps()) {
            jdbc.update(
                    "INSERT INTO der.capture_workflow_step "
                            + "(step_id, workflow_id, ordinal, display_name, owner_role, "
                            + " owner_device_id, step_kind, section_kind, section_ref) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    s.stepId(), w.workflowId(), s.ordinal(), s.displayName(),
                    s.ownerRole().name(), s.ownerDeviceId(), s.stepKind().name(),
                    s.sectionKind().name(), s.sectionRef());
            for (final CaptureWorkflowField f : s.fields()) {
                jdbc.update("INSERT INTO der.capture_workflow_field "
                                + "(step_id, field_ref, requirement, "
                                + " owner_role, owner_device_id) "
                                + "VALUES (?, ?, ?, ?, ?)",
                        s.stepId(), f.fieldRef(), f.requirement().name(),
                        f.ownerRole() == null ? null : f.ownerRole().name(),
                        f.ownerDeviceId());
            }
        }
        for (final CaptureWorkflowDependency d : w.dependencies()) {
            jdbc.update("INSERT INTO der.capture_workflow_dependency "
                            + "(step_id, depends_on_step_id, dependency_kind) VALUES (?, ?, ?)",
                    d.stepId(), d.dependsOnStepId(), d.kind().name());
        }
        if (rows == 0) {
            throw new IllegalStateException("upsert returned 0 affected rows");
        }
        return w;
    }

    public int delete(final UUID workflowId) {
        if (workflowId == null) {
            return 0;
        }
        return jdbc.update("DELETE FROM der.capture_workflow WHERE workflow_id = ?",
                workflowId);
    }

    @Transactional
    public CaptureWorkflowRun insertRun(final CaptureWorkflowRun run) {
        Objects.requireNonNull(run, "run");
        jdbc.update(
                "INSERT INTO der.capture_workflow_run "
                        + "(run_id, workflow_id, workflow_version, business_key, "
                        + " current_step_id, state, created_at, updated_at, created_by, "
                        + " blocking_reason) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                run.runId(), run.workflowId(), run.workflowVersion(), run.businessKey(),
                run.currentStepId(), run.state().name(),
                Timestamp.from(run.createdAt()),
                Timestamp.from(run.updatedAt()),
                run.createdBy(),
                run.blockingReason());
        return run;
    }

    public int updateRunState(final UUID runId, final CaptureWorkflowRun.State state,
                                 final Instant updatedAt) {
        Objects.requireNonNull(runId, "runId");
        Objects.requireNonNull(state, "state");
        return jdbc.update(
                "UPDATE der.capture_workflow_run SET state = ?, updated_at = ? "
                        + "WHERE run_id = ?",
                state.name(), Timestamp.from(updatedAt), runId);
    }

    public Optional<CaptureWorkflowRun> findRun(final UUID runId) {
        if (runId == null) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(jdbc.queryForObject(
                    "SELECT run_id, workflow_id, workflow_version, business_key, "
                            + "current_step_id, state, created_at, updated_at, created_by, "
                        + "submission_journal_op_id, submission_error, "
                        + "blocking_reason "
                            + "FROM der.capture_workflow_run WHERE run_id = ?",
                    runMapper(), runId));
        } catch (EmptyResultDataAccessException ex) {
            return Optional.empty();
        }
    }

    public int countContributions(final UUID runId) {
        if (runId == null) {
            return 0;
        }
        final Integer n = jdbc.queryForObject(
                "SELECT count(*) FROM der.capture_workflow_step_contribution WHERE run_id = ?",
                Integer.class, runId);
        return n == null ? 0 : n;
    }

    public List<CaptureWorkflowRun> findRuns(final UUID workflowId) {
        if (workflowId == null) {
            return List.of();
        }
        return jdbc.query(
                "SELECT run_id, workflow_id, workflow_version, business_key, "
                        + "current_step_id, state, created_at, updated_at, created_by, "
                        + "submission_journal_op_id, submission_error, "
                        + "blocking_reason "
                        + "FROM der.capture_workflow_run WHERE workflow_id = ? "
                        + "ORDER BY created_at DESC",
                runMapper(), workflowId);
    }

    public Optional<CaptureWorkflowRun> findRunByKey(final UUID workflowId,
                                                        final int workflowVersion,
                                                        final String businessKey) {
        if (workflowId == null || businessKey == null) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(jdbc.queryForObject(
                    "SELECT run_id, workflow_id, workflow_version, business_key, "
                            + "current_step_id, state, created_at, updated_at, created_by, "
                        + "submission_journal_op_id, submission_error, "
                        + "blocking_reason "
                            + "FROM der.capture_workflow_run "
                            + "WHERE workflow_id = ? AND workflow_version = ? "
                            + "  AND business_key = ?",
                    runMapper(), workflowId, workflowVersion, businessKey));
        } catch (EmptyResultDataAccessException ex) {
            return Optional.empty();
        }
    }

    private CaptureWorkflow hydrate(final HeaderRow h) {
        final List<CaptureWorkflowStep> steps = jdbc.query(
                "SELECT step_id, workflow_id, ordinal, display_name, owner_role, "
                        + " owner_device_id, step_kind, section_kind, section_ref "
                        + "FROM der.capture_workflow_step WHERE workflow_id = ? "
                        + "ORDER BY ordinal ASC",
                (ResultSet rs, int row) -> {
                    final UUID stepId = (UUID) rs.getObject("step_id");
                    final List<CaptureWorkflowField> fields = jdbc.query(
                            "SELECT step_id, field_ref, requirement, "
                                    + " owner_role, owner_device_id "
                                    + "FROM der.capture_workflow_field WHERE step_id = ? "
                                    + "ORDER BY field_ref ASC",
                            (fr, fi) -> {
                                final String ownerRole = fr.getString("owner_role");
                                return new CaptureWorkflowField(
                                        (UUID) fr.getObject("step_id"),
                                        fr.getString("field_ref"),
                                        CaptureWorkflowField.Requirement.valueOf(
                                                fr.getString("requirement")),
                                        ownerRole == null ? null
                                            : CaptureWorkflowStep.OwnerRole.valueOf(ownerRole),
                                        (UUID) fr.getObject("owner_device_id"));
                            },
                            stepId);
                    return new CaptureWorkflowStep(stepId,
                            (UUID) rs.getObject("workflow_id"),
                            rs.getInt("ordinal"),
                            rs.getString("display_name"),
                            CaptureWorkflowStep.OwnerRole.valueOf(rs.getString("owner_role")),
                            (UUID) rs.getObject("owner_device_id"),
                            CaptureWorkflowStep.StepKind.valueOf(rs.getString("step_kind")),
                            fields,
                            CaptureWorkflowStep.SectionKind.valueOf(rs.getString("section_kind")),
                            rs.getString("section_ref"));
                }, h.workflowId);
        final List<CaptureWorkflowDependency> deps = jdbc.query(
                "SELECT step_id, depends_on_step_id, dependency_kind "
                        + "FROM der.capture_workflow_dependency "
                        + "WHERE step_id IN (SELECT step_id FROM der.capture_workflow_step "
                        + "                  WHERE workflow_id = ?)",
                (ResultSet rs, int row) -> new CaptureWorkflowDependency(
                        (UUID) rs.getObject("step_id"),
                        (UUID) rs.getObject("depends_on_step_id"),
                        CaptureWorkflowDependency.Kind.valueOf(rs.getString("dependency_kind"))),
                h.workflowId);
        return new CaptureWorkflow(h.workflowId, h.displayName,
                CaptureWorkflow.BindingKind.valueOf(h.boundKind),
                h.boundId, h.enabled, h.version, h.createdAt, h.updatedAt, h.createdBy,
                steps, deps, h.requiresApproval, h.defaultDeviceId);
    }

    private RowMapper<HeaderRow> headerMapper() {
        return (ResultSet rs, int row) -> new HeaderRow(
                (UUID) rs.getObject("workflow_id"),
                rs.getString("display_name"),
                rs.getString("bound_metadata_kind"),
                rs.getString("bound_metadata_id"),
                rs.getBoolean("enabled"),
                rs.getInt("version"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant(),
                (UUID) rs.getObject("created_by"),
                rs.getBoolean("requires_approval"),
                (UUID) rs.getObject("default_device_id"));
    }

    private RowMapper<CaptureWorkflowRun> runMapper() {
        return (ResultSet rs, int row) -> new CaptureWorkflowRun(
                (UUID) rs.getObject("run_id"),
                (UUID) rs.getObject("workflow_id"),
                rs.getInt("workflow_version"),
                rs.getString("business_key"),
                (UUID) rs.getObject("current_step_id"),
                CaptureWorkflowRun.State.valueOf(rs.getString("state")),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant(),
                (UUID) rs.getObject("created_by"),
                (UUID) rs.getObject("submission_journal_op_id"),
                rs.getString("submission_error"),
                rs.getString("blocking_reason"));
    }

    /** V135 — flags every in-flight run whose current step is owned by
     *  {@code deviceId} with the given {@code reason} (typically
     *  {@code DEVICE_REVOKED}). Idempotent: a run that already carries
     *  a blocking_reason is left alone so the first reason wins.
     *  Returns the number of rows marked. */
    public int markRunsBlockedForDevice(final UUID deviceId, final String reason,
                                          final Instant now) {
        Objects.requireNonNull(deviceId, "deviceId");
        Objects.requireNonNull(reason, "reason");
        return jdbc.update(
                "UPDATE der.capture_workflow_run r SET "
                        + "blocking_reason = ?, updated_at = ? "
                        + "WHERE r.state IN ('OPEN', 'AWAITING') "
                        + "  AND r.blocking_reason IS NULL "
                        + "  AND EXISTS ("
                        + "    SELECT 1 FROM der.capture_workflow_step s "
                        + "    WHERE s.step_id = r.current_step_id "
                        + "      AND s.owner_device_id = ?)",
                reason, Timestamp.from(now), deviceId);
    }

    /** V135 — swap the owner device on a single step. Returns the row
     *  count (0 if the step doesn't exist). The caller (reassign flow)
     *  is responsible for the APPROVED invariant + clearing any
     *  blocking_reason on affected runs. */
    public int updateStepOwnerDevice(final UUID stepId, final UUID newOwnerDeviceId) {
        Objects.requireNonNull(stepId, "stepId");
        return jdbc.update(
                "UPDATE der.capture_workflow_step SET owner_device_id = ? "
                        + "WHERE step_id = ?",
                newOwnerDeviceId, stepId);
    }

    /** V135 — clear the blocking reason on a single run. Used by the
     *  reassign flow after the step's owner is swapped. */
    public int clearRunBlockingReason(final UUID runId, final Instant now) {
        Objects.requireNonNull(runId, "runId");
        return jdbc.update(
                "UPDATE der.capture_workflow_run SET blocking_reason = NULL, "
                        + "updated_at = ? WHERE run_id = ?",
                Timestamp.from(now), runId);
    }

    /** V135 — clears {@code DEVICE_REVOKED} blocking_reason on runs
     *  whose current step points at {@code deviceId}. Called when the
     *  device is re-approved or the step is reassigned via the admin
     *  UI. Returns the number of rows cleared. */
    public int clearBlockingReasonForDevice(final UUID deviceId, final String reason,
                                              final Instant now) {
        Objects.requireNonNull(deviceId, "deviceId");
        Objects.requireNonNull(reason, "reason");
        return jdbc.update(
                "UPDATE der.capture_workflow_run r SET "
                        + "blocking_reason = NULL, updated_at = ? "
                        + "WHERE r.blocking_reason = ? "
                        + "  AND EXISTS ("
                        + "    SELECT 1 FROM der.capture_workflow_step s "
                        + "    WHERE s.step_id = r.current_step_id "
                        + "      AND s.owner_device_id = ?)",
                Timestamp.from(now), reason, deviceId);
    }

    /** V055 — stamp the compiled submission's journal op id (or an
     *  error message) on the run so operators can trace it. */
    public int setRunSubmission(final UUID runId, final UUID journalOpId,
                                  final String error, final Instant updatedAt) {
        return jdbc.update(
                "UPDATE der.capture_workflow_run SET "
                        + "submission_journal_op_id = ?, "
                        + "submission_error = ?, "
                        + "updated_at = ? "
                        + "WHERE run_id = ?",
                journalOpId, error, Timestamp.from(updatedAt), runId);
    }

    private record HeaderRow(UUID workflowId, String displayName, String boundKind,
                              String boundId, boolean enabled, int version,
                              Instant createdAt, Instant updatedAt, UUID createdBy,
                              boolean requiresApproval, UUID defaultDeviceId) { }
}
