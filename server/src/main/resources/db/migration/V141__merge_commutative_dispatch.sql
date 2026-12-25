-- V141 -- ADR-0042 Phase C: COMMUTATIVE dispatch path for aggregate counters.
--
-- Adds one table + flips merge_policy for AGGREGATE_DATA_VALUE from
-- MANUAL to COMMUTATIVE with a filter restricting the auto-sum path
-- to numeric data elements aggregated by SUM / COUNT. Other
-- aggregate value types (text, bool, option-set) fall through to
-- MANUAL via the dispatcher's filter check.
--
-- Backward compatible:
--   1. Pre-ADR-0042 peers that send no mergeHint hit the MANUAL
--      fallback path (unchanged).
--   2. Rollback = drop commutative_head + revert the UPDATE. No
--      existing journal data moves.

SET search_path = der, public;

-- (1) commutative_head -- running sum per logical_key for COMMUTATIVE
-- entity types. Separate from logical_head (LWW) because the
-- semantics differ: LWW replaces the pointer to a winning operation;
-- COMMUTATIVE accumulates a numeric total across every contributing
-- operation, each of which is also traced in merge_provenance.
CREATE TABLE IF NOT EXISTS commutative_head (
    logical_key     TEXT PRIMARY KEY,
    entity_type     TEXT NOT NULL,
    running_sum     NUMERIC NOT NULL DEFAULT 0,
    contributor_count INTEGER NOT NULL DEFAULT 0,
    last_operation_id UUID REFERENCES operation_journal(operation_id)
                      ON DELETE SET NULL,
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS ix_commutative_head_entity_type
    ON commutative_head (entity_type);

COMMENT ON TABLE commutative_head IS
    'ADR-0042 Phase C -- running numeric total per logical_key for '
    'COMMUTATIVE-classified entity types. PeerOperationsController '
    'adds the incoming payload.value to running_sum and writes a '
    'merge_provenance row per contributor. Readers (admin UI merged-'
    'from drawer) see both the total and the full contributor list.';
COMMENT ON COLUMN commutative_head.contributor_count IS
    'Bumped on every merged contribution so the admin UI can render '
    '"summed from N devices" without re-joining merge_provenance.';

-- (2) Flip AGGREGATE_DATA_VALUE to COMMUTATIVE with a filter so only
-- numeric SUM/COUNT data elements auto-merge. Text / bool / option-set
-- rows still fall through to MANUAL via the dispatcher's filter check.
UPDATE merge_policy
   SET merge_class    = 'COMMUTATIVE',
       applies_filter = '{"valueType":["INTEGER","INTEGER_ZERO_OR_POSITIVE","NUMBER"],"aggregationType":["SUM","COUNT"]}'::jsonb,
       updated_at     = now()
 WHERE entity_type = 'AGGREGATE_DATA_VALUE'
   AND merge_class  = 'MANUAL';
