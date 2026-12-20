SET search_path = der, public;

-- RUNNING with a payload represents an accepted, unfinished import.
-- The worker claims it under a transaction-scoped row lock.
ALTER TABLE tracker_job ADD COLUMN request_json JSONB;
CREATE INDEX ix_tracker_job_pending ON tracker_job (created_at, job_id)
    WHERE status = 'RUNNING' AND request_json IS NOT NULL;

-- Old inline jobs cannot be replayed because they never stored a request.
UPDATE tracker_job SET status = 'FAILED', completed_at = now(),
    error_message = 'Interrupted legacy import; review records before resubmitting'
WHERE status = 'RUNNING' AND request_json IS NULL;
