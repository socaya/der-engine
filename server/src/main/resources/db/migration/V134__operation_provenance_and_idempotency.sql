-- Phase 1 (Proposal §2.5, §3.3): First-class client operation idempotency and
-- provenance columns on der.operation_journal, plus carrier/originator tracking
-- for peer-relayed operations.

SET search_path = der, public;

ALTER TABLE operation_journal
    ADD COLUMN IF NOT EXISTS client_operation_id UUID,
    ADD COLUMN IF NOT EXISTS device_id TEXT,
    ADD COLUMN IF NOT EXISTS base_revision INTEGER,
    ADD COLUMN IF NOT EXISTS metadata_snapshot_id BIGINT,
    ADD COLUMN IF NOT EXISTS carrier_device_id TEXT;

CREATE UNIQUE INDEX IF NOT EXISTS ux_operation_journal_client_op_id
    ON operation_journal (client_operation_id)
    WHERE client_operation_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS ix_operation_journal_state_type_created
    ON operation_journal (state, entity_type, created_at ASC);
