-- V135: capture_workflow_run blocking reason.
--
-- When a device is REVOKED, runs whose current step is owned by that
-- device are flagged with blocking_reason = 'DEVICE_REVOKED' by the
-- WorkflowAssignmentReconciler. The admin UI surfaces a banner on
-- /workflows/runs/<id> and offers reassignment; the step-7 reassign
-- flow clears the column, as does re-approval of the device.
--
-- Nullable column — existing runs keep working unchanged.

SET search_path = der, public;

ALTER TABLE capture_workflow_run
    ADD COLUMN IF NOT EXISTS blocking_reason VARCHAR(64);

CREATE INDEX IF NOT EXISTS ix_capture_workflow_run_blocking_reason
    ON capture_workflow_run (blocking_reason)
    WHERE blocking_reason IS NOT NULL;
