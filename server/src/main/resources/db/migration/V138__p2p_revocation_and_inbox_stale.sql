-- V138 -- P2P hardening (post-Phase-6 audit):
--
--   1. `revoked_device` table -- explicit revocation list consulted by
--      PeerOperationsController. A revoked device cannot carry peer
--      operations, originate attested operations, or participate in the
--      mesh handoff loop. Separate table (rather than a column on
--      network_peer) because peer operations identify devices by
--      opaque deviceId strings that may not have a matching
--      network_peer row (mobile clients, browser sessions).
--
--   2. Partial index on workflow_import_inbox(status, received_at) --
--      backs the stale-drain Quartz job that marks PENDING entries
--      older than the configured cutoff as STALE so operators don't
--      stare at frozen-forever runs when an originator device goes
--      dark.
--
--   3. STALE status admitted into workflow_import_inbox.status check
--      constraint.
--
-- Backward compatible: no existing rows migrate; the reaper writes
-- STALE only to new PENDING rows that age past the cutoff.

SET search_path = der, public;

-- (1) revoked_device
CREATE TABLE IF NOT EXISTS revoked_device (
    device_id    TEXT PRIMARY KEY,
    revoked_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    revoked_by   UUID REFERENCES edge_user(user_id) ON DELETE SET NULL,
    reason       TEXT
);

COMMENT ON TABLE revoked_device IS
    'Post-Phase-6 P2P hardening -- explicit device revocation list. '
    'PeerOperationsController rejects carrier or originator deviceIds '
    'present here with HTTP 403 before touching the operation journal.';

-- (2) stale-drain index
CREATE INDEX IF NOT EXISTS ix_workflow_import_inbox_pending_age
    ON workflow_import_inbox (received_at)
    WHERE status = 'PENDING';

-- (3) admit STALE status
ALTER TABLE workflow_import_inbox
    DROP CONSTRAINT IF EXISTS workflow_import_inbox_status_check;
ALTER TABLE workflow_import_inbox
    ADD CONSTRAINT workflow_import_inbox_status_check
    CHECK (status IN ('PENDING', 'ACCEPTED', 'REJECTED', 'STALE'));

COMMENT ON COLUMN workflow_import_inbox.status IS
    'PENDING -- awaiting operator review; '
    'ACCEPTED/REJECTED -- operator decision; '
    'STALE -- aged past the reaper cutoff with no decision (originator '
    'device offline or never came back). Decided via '
    'WorkflowImportInboxReaperJob; displayed separately in the inbox UI.';
