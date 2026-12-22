-- Gap-#4 — turn the tracker_job envelope into a real persistent
-- queue. Pre-gap the "async" import ran inline and the row was only
-- used to serve the ImportSummary on a later poll; the client was
-- still blocked until the import finished. Gap-#4 adds QUEUED +
-- CANCELLED states, persists the raw bundle + strategy + progress
-- so a background worker (Quartz) can pick jobs up, and the HTTP
-- response returns 202 immediately on enqueue.
--
-- Changes:
--   * extend the status CHECK to include QUEUED + CANCELLED.
--   * payload_json carries the raw bundle the worker will process.
--   * strategy carries the import strategy from ?importStrategy=.
--   * progress_json carries per-object-type counters the worker
--     updates as it imports so pollers can show live progress.
--   * client_ip + user_agent cached so the worker can thread them
--     into the per-row journal/audit entries (preserves the
--     originating request's attribution).
--
-- Backwards-compat: pre-gap RUNNING rows (synchronous imports)
-- keep working — nothing requires the new columns.

SET search_path = der, public;

-- Extend the status CHECK. Postgres can't ALTER CHECK in place, so
-- drop + re-add. The existing data only has RUNNING/COMPLETED/FAILED
-- values which all remain valid.
ALTER TABLE tracker_job
    DROP CONSTRAINT IF EXISTS tracker_job_status_check;
ALTER TABLE tracker_job
    ADD CONSTRAINT tracker_job_status_check
    CHECK (status IN ('QUEUED', 'RUNNING', 'COMPLETED', 'FAILED', 'CANCELLED'));

ALTER TABLE tracker_job
    ADD COLUMN IF NOT EXISTS payload_json  JSONB,
    ADD COLUMN IF NOT EXISTS strategy      TEXT
        CHECK (strategy IS NULL OR strategy IN ('CREATE_AND_UPDATE', 'DELETE')),
    ADD COLUMN IF NOT EXISTS progress_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    ADD COLUMN IF NOT EXISTS client_ip     TEXT,
    ADD COLUMN IF NOT EXISTS user_agent    TEXT,
    ADD COLUMN IF NOT EXISTS started_at    TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS cancelled_at  TIMESTAMPTZ;

-- Index for the worker's SELECT ... FOR UPDATE SKIP LOCKED claim.
CREATE INDEX IF NOT EXISTS ix_tracker_job_queued_created
    ON tracker_job (created_at) WHERE status = 'QUEUED';

COMMENT ON COLUMN tracker_job.payload_json IS
    'Raw tracker bundle the worker will import (only set on QUEUED '
    'jobs; cleared after a successful transition to a terminal state '
    'by an out-of-band retention sweep).';
COMMENT ON COLUMN tracker_job.progress_json IS
    'Per-object-type counters (trackedEntities, enrollments, events, '
    'relationships) the worker updates incrementally. Readers poll '
    '/api/tracker/jobs/{id} to render a progress bar.';
