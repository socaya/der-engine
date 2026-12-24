-- V140 -- ADR-0042 Phase B: wire up the LWW dispatch path.
--
-- Adds one table + flips the seeded merge_class on three entity
-- types so peer operations carrying a mergeHint now get LWW
-- treatment instead of the MANUAL fallback.
--
-- Backward compatible in two directions:
--   1. Pre-ADR-0042 peers that send no mergeHint still hit the
--      MANUAL path (insert as PENDING, let ConflictReviewService
--      pick up divergences later). PeerOperationsController only
--      enters the LWW branch when (merge_policy says LWW) AND
--      (mergeHint + logicalKey present in body).
--   2. Rollback = drop logical_head + revert the three UPDATEs.
--      No existing data moves or disappears.

SET search_path = der, public;

-- (1) logical_head -- current winner per logical_key.
--
-- One row per distinct logical_key (e.g. 'EVENT:eventUid',
-- 'ENROLLMENT:enrollmentUid', 'TEI:teiUid:attrUid'). Rows are
-- upserted by PeerOperationsController when an LWW-classified
-- operation lands and either (a) establishes the first head for
-- a logical_key, or (b) displaces an older head. Displaced head's
-- operation_id lands in historic_divergence.
CREATE TABLE IF NOT EXISTS logical_head (
    logical_key       TEXT PRIMARY KEY,
    operation_id      UUID NOT NULL REFERENCES operation_journal(operation_id)
                      ON DELETE CASCADE,
    entity_type       TEXT NOT NULL,
    client_timestamp  TIMESTAMPTZ NOT NULL,
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS ix_logical_head_entity_type
    ON logical_head (entity_type);

COMMENT ON TABLE logical_head IS
    'ADR-0042 Phase B -- current winning operation per logical_key for '
    'LWW-classified entity types. One row per logical_key; PeerOperationsController '
    'compares incoming clientTimestamp against the row before deciding to '
    'insert + displace or discard.';
COMMENT ON COLUMN logical_head.client_timestamp IS
    'ISO-8601 stamp the originating device wrote at operation-authoring '
    'time. NOT the carrier delivery time. LWW uses this + '
    '(operation_id lex as tiebreak) to order writes.';

-- (2) Flip the three LWW-friendly entity types to the LWW class.
--
-- ADR-0042 Phase B lists: EVENT, ENROLLMENT, TRACKED_ENTITY. Each is a
-- metadata-shaped field edit (status, dates, attributes) where last-
-- write-wins with a clientTimestamp is operationally the right call;
-- the losing edit lands in historic_divergence so audit still holds.
--
-- Pilots that want the previous MANUAL behaviour back can flip these
-- rows back via the admin UI override (Phase E) -- no migration
-- needed, the row is just a row.
UPDATE merge_policy
   SET merge_class = 'LWW',
       updated_at  = now()
 WHERE entity_type IN ('EVENT', 'ENROLLMENT', 'TRACKED_ENTITY')
   AND merge_class = 'MANUAL';
