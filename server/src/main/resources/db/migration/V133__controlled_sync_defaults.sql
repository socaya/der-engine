-- Controlled Synchronisation defaults (Proposal alignment).
--
-- 1. Adds MANUAL (operator-triggered on-demand) to sync_policy.mode alongside
--    SCHEDULED, INSTANT, and PAUSED.
-- 2. Updates the seeded GLOBAL default from noisy 1-minute polling to calm
--    5-minute batched Controlled Synchronisation (SCHEDULED · 0 */5 * * * ? ·
--    BULK · max 200 · PARTIAL conflict isolation).

SET search_path = der, public;

ALTER TABLE sync_policy
    DROP CONSTRAINT IF EXISTS sync_policy_mode_check;
ALTER TABLE sync_policy
    ADD CONSTRAINT sync_policy_mode_check
        CHECK (mode = ANY (ARRAY[
            'INSTANT'::text,
            'SCHEDULED'::text,
            'MANUAL'::text,
            'PAUSED'::text
        ]));

UPDATE sync_policy
   SET schedule_cron    = '0 */5 * * * ?',
       dispatch_mode    = 'BULK',
       bulk_max_items   = 200,
       bulk_atomic_mode = 'PARTIAL'
 WHERE scope = 'GLOBAL'
   AND mode = 'SCHEDULED'
   AND (schedule_cron = '0 * * * * ?' OR schedule_cron IS NULL);
