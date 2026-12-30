-- V145 — Policy-driven DER Workflows: enforcement mode, sync gating, session
-- device binding, and explicit handover queue tracking (LAN + P2P).

-- 1. Workflow-level policy columns (backward-compatible defaults)
ALTER TABLE der.capture_workflow
    ADD COLUMN IF NOT EXISTS enforcement_mode VARCHAR(16) NOT NULL DEFAULT 'ADVISORY'
        CHECK (enforcement_mode IN ('STRICT', 'ADVISORY', 'OPEN')),
    ADD COLUMN IF NOT EXISTS sync_policy VARCHAR(24) NOT NULL DEFAULT 'IMMEDIATE'
        CHECK (sync_policy IN ('IMMEDIATE', 'ON_RUN_COMPLETE', 'ON_APPROVAL')),
    ADD COLUMN IF NOT EXISTS target_app_key VARCHAR(64),
    ADD COLUMN IF NOT EXISTS scope_reads BOOLEAN NOT NULL DEFAULT FALSE;

-- Sync existing requires_approval workflows to ON_APPROVAL sync_policy
UPDATE der.capture_workflow
   SET sync_policy = 'ON_APPROVAL'
 WHERE requires_approval = TRUE
   AND sync_policy = 'IMMEDIATE';

-- 2. Bind enrolled device identity to authenticated edge_session so stock
--    DHIS2 iframe apps automatically inherit verified device identity.
ALTER TABLE der.edge_session
    ADD COLUMN IF NOT EXISTS device_id UUID;

CREATE INDEX IF NOT EXISTS ix_edge_session_device_id
    ON der.edge_session (device_id)
    WHERE device_id IS NOT NULL;

-- 3. Handover ledger — tracks incoming/outgoing handovers between service
--    points across LAN and P2P mesh so DER Client renders a lightweight
--    Handover Queue that deep-links directly into the real capture app.
CREATE TABLE IF NOT EXISTS der.workflow_handover (
    handover_id     UUID PRIMARY KEY,
    workflow_id     UUID NOT NULL
        REFERENCES der.capture_workflow (workflow_id) ON DELETE CASCADE,
    run_id          UUID NOT NULL
        REFERENCES der.capture_workflow_run (run_id) ON DELETE CASCADE,
    step_id         UUID NOT NULL,
    step_ordinal    INTEGER NOT NULL DEFAULT 0,
    step_name       TEXT NOT NULL,
    workflow_name   TEXT NOT NULL,
    business_key    TEXT NOT NULL,
    subject_label   TEXT NOT NULL,
    target_app_key  VARCHAR(64) NOT NULL DEFAULT 'capture',
    deep_link_url   TEXT NOT NULL,
    from_user_id    UUID,
    from_device_id  UUID,
    to_device_id    UUID,
    to_role         VARCHAR(32),
    transport       VARCHAR(24) NOT NULL DEFAULT 'LAN'
        CHECK (transport IN ('LAN', 'P2P', 'OFFLINE_QUEUE')),
    status          VARCHAR(24) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'DELIVERED', 'OPENED', 'COMPLETED', 'REJECTED')),
    note            TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (run_id, step_id)
);

CREATE INDEX IF NOT EXISTS ix_workflow_handover_to_device_status
    ON der.workflow_handover (to_device_id, status, updated_at DESC);

CREATE INDEX IF NOT EXISTS ix_workflow_handover_to_role_status
    ON der.workflow_handover (to_role, status, updated_at DESC);

CREATE INDEX IF NOT EXISTS ix_workflow_handover_run
    ON der.workflow_handover (run_id, updated_at DESC);
