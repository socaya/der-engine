-- V146 — Data-domain classification (AGGREGATE | EVENT | TRACKER) on workflow_handover
-- so Web Client, DHIS2/DER apps, and Android surface domain-scoped queues & handovers.

ALTER TABLE der.workflow_handover
    ADD COLUMN IF NOT EXISTS data_domain VARCHAR(16) NOT NULL DEFAULT 'TRACKER'
        CHECK (data_domain IN ('AGGREGATE', 'EVENT', 'TRACKER'));

UPDATE der.workflow_handover h
   SET data_domain = CASE
       WHEN w.bound_metadata_kind IN ('DATA_SET', 'DATA_SET_SECTION', 'DATA_ELEMENT') THEN 'AGGREGATE'
       WHEN EXISTS (
           SELECT 1 FROM der.metadata_program p
            WHERE p.dhis2_uid = w.bound_metadata_id
              AND p.program_type = 'WITHOUT_REGISTRATION'
       ) THEN 'EVENT'
       ELSE 'TRACKER'
   END
  FROM der.capture_workflow w
 WHERE w.workflow_id = h.workflow_id;

CREATE INDEX IF NOT EXISTS ix_workflow_handover_domain_status
    ON der.workflow_handover (data_domain, status, updated_at DESC);
