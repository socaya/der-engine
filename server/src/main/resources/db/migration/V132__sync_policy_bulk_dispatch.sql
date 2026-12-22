-- Bulk DHIS2 synchronisation dispatch controls on sync_policy.
--
-- Allows administrators to configure per-domain (and GLOBAL) whether
-- outbound writes to Central DHIS2 are batched into bulk payloads
-- (POST /api/dataValueSets, POST /api/completeDataSetRegistrations,
-- POST /api/tracker) or sent one operation per HTTP request, along
-- with max items per HTTP request and conflict isolation mode.

ALTER TABLE sync_policy
    ADD COLUMN IF NOT EXISTS dispatch_mode VARCHAR(16) NOT NULL DEFAULT 'BULK',
    ADD COLUMN IF NOT EXISTS bulk_max_items INT NOT NULL DEFAULT 200,
    ADD COLUMN IF NOT EXISTS bulk_atomic_mode VARCHAR(16) NOT NULL DEFAULT 'PARTIAL';

ALTER TABLE sync_policy
    DROP CONSTRAINT IF EXISTS sync_policy_dispatch_mode_check;
ALTER TABLE sync_policy
    ADD CONSTRAINT sync_policy_dispatch_mode_check
        CHECK (dispatch_mode IN ('BULK', 'SINGLE'));

ALTER TABLE sync_policy
    DROP CONSTRAINT IF EXISTS sync_policy_bulk_max_items_check;
ALTER TABLE sync_policy
    ADD CONSTRAINT sync_policy_bulk_max_items_check
        CHECK (bulk_max_items BETWEEN 10 AND 1000);

ALTER TABLE sync_policy
    DROP CONSTRAINT IF EXISTS sync_policy_bulk_atomic_mode_check;
ALTER TABLE sync_policy
    ADD CONSTRAINT sync_policy_bulk_atomic_mode_check
        CHECK (bulk_atomic_mode IN ('PARTIAL', 'ALL'));
