-- V139 -- ADR-0042 Phase A scaffolding for the P2P conflict merge
-- protocol. Reversible: no behaviour change on the wire. Three tables
-- + a seed row per OperationJournalEntry.EntityType, all defaulting
-- to MANUAL so existing behaviour (conflict review for every divergence)
-- is preserved verbatim.
--
-- Phases B..E (per ADR-0042 phased rollout) wire these tables into
-- PeerOperationsController.ingestPeerOperation(), add the DPP
-- mergeHint envelope, and expose the override surface in admin-ui.
-- None of that happens in this migration -- Phase A is pure
-- scaffolding so the implementation can grow incrementally on top.
--
-- To revert Phase A: DROP TABLE merge_policy, merge_provenance,
-- historic_divergence. No other table references them yet.

SET search_path = der, public;

-- (1) merge_policy -- per-entity-type merge class + optional filter.
CREATE TABLE IF NOT EXISTS merge_policy (
    entity_type     TEXT PRIMARY KEY,
    merge_class     TEXT NOT NULL
                    CHECK (merge_class IN ('LWW', 'COMMUTATIVE', 'MANUAL')),
    applies_filter  JSONB,
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by      UUID REFERENCES edge_user(user_id) ON DELETE SET NULL
);

COMMENT ON TABLE merge_policy IS
    'ADR-0042 Phase A -- per-entity-type merge class. Seeded to MANUAL '
    'for every EntityType; operator overrides land here via the admin UI '
    'in Phase E. Rows are consulted by PeerOperationsController starting '
    'in Phase B to classify incoming peer operations.';
COMMENT ON COLUMN merge_policy.applies_filter IS
    'Optional JSON filter further qualifying the merge class, e.g. '
    '{"valueType":["INTEGER","NUMBER"],"aggregationType":["SUM","COUNT"]} '
    'for AGGREGATE_DATA_VALUE rows that qualify for COMMUTATIVE. Null '
    'means the merge_class applies to all rows of this entity_type.';

-- Seed every current EntityType as MANUAL (matches ADR-0042 Phase A:
-- "No behaviour change on wire"). The subset promoted to LWW /
-- COMMUTATIVE in later phases flips via UPDATE + admin override, not
-- another migration.
INSERT INTO merge_policy (entity_type, merge_class) VALUES
    ('AGGREGATE_DATA_VALUE',          'MANUAL'),
    ('EVENT',                         'MANUAL'),
    ('TRACKED_ENTITY',                'MANUAL'),
    ('ENROLLMENT',                    'MANUAL'),
    ('PROGRAM_STAGE_EVENT',           'MANUAL'),
    ('RELATIONSHIP',                  'MANUAL'),
    ('ENROLMENT_NOTE',                'MANUAL'),
    ('AGGREGATE_DATASET_COMPLETION',  'MANUAL')
    ON CONFLICT (entity_type) DO NOTHING;

-- (2) merge_provenance -- Phase C writes one row per source operation
-- that contributed to a COMMUTATIVE-merged row. Lets the admin UI
-- render "merged from" drawers tracing summed aggregates back to the
-- devices that contributed.
CREATE TABLE IF NOT EXISTS merge_provenance (
    merged_operation_id   UUID NOT NULL REFERENCES operation_journal(operation_id)
                          ON DELETE CASCADE,
    source_operation_id   UUID NOT NULL REFERENCES operation_journal(operation_id)
                          ON DELETE CASCADE,
    contribution_json     JSONB,
    merged_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (merged_operation_id, source_operation_id)
);

COMMENT ON TABLE merge_provenance IS
    'ADR-0042 Phase C -- one row per source operation that contributed '
    'to a COMMUTATIVE-merged aggregate. Written by PeerOperationsController '
    'when it applies a COMMUTATIVE merge; read by the admin-ui "merged '
    'from" drawer. Empty in Phase A.';

CREATE INDEX IF NOT EXISTS ix_merge_provenance_source
    ON merge_provenance (source_operation_id);

-- (3) historic_divergence -- Phase B writes one row per LWW loser so
-- displaced edits stay traceable (NFR-21 audit chain requirement).
CREATE TABLE IF NOT EXISTS historic_divergence (
    logical_key                TEXT NOT NULL,
    operation_id               UUID NOT NULL REFERENCES operation_journal(operation_id)
                               ON DELETE CASCADE,
    displaced_at               TIMESTAMPTZ NOT NULL DEFAULT now(),
    displaced_by_operation_id  UUID NOT NULL REFERENCES operation_journal(operation_id)
                               ON DELETE CASCADE,
    PRIMARY KEY (logical_key, operation_id)
);

COMMENT ON TABLE historic_divergence IS
    'ADR-0042 Phase B -- one row per LWW loser. Preserves audit trail '
    'for displaced edits so NFR-21 chain-of-custody holds even when '
    'the newer write wins. Empty in Phase A.';

CREATE INDEX IF NOT EXISTS ix_historic_divergence_displaced_by
    ON historic_divergence (displaced_by_operation_id);
