# ADR-0042: P2P conflict merge protocol

- Status: DRAFT
- Date: 2026-12-25
- Deciders: socaya
- Supersedes: nothing (fills the gap left by ADR-0038 DPP/1)
- Related: ADR-0038 (DER Peer Protocol v1), ADR-0004 (offline-first journal),
  ADR-0015 (single-OU device binding), ADR-0034 ("last pulled {ago}"
  provenance chip)

## Context

DER's P2P mesh (ADR-0038 DPP/1) today carries three resource families
between devices: `workflow`, `journal`, and `metadata`. Each is
idempotent at the wire level via `(sourceDevice, resource, seq)` +
`payload.operationId` dedup. That is sufficient to prevent **duplicate
application**, but it does not prevent **divergence** -- two devices
applying different operations to the same logical object while the
edge server is offline, then both carrying their version back to the
edge when it returns.

Current behaviour when divergence happens:

- **Aggregate data values**: the second write to the same
  `(dataSet, orgUnit, period, dataElement, coc)` overwrites the first
  via the standard DHIS2 `DataValueSet` import semantics; the
  loser's `OperationJournalEntry` is stamped `CENTRAL_REJECTED` or
  `CENTRAL_DIVERGED` and lands in `ConflictReviewService` for an
  operator to reconcile manually.
- **Tracker events**: same pattern via the operation-journal publisher.
- **Workflow runs**: two devices advancing the same step concurrently
  produces two inbox entries (one per route), both PENDING; an
  operator decides which to apply.

What is **missing**:

1. **Detection on the wire.** DPP/1 has no notion of "I already applied
   a competing version of operation X". A device receives
   `run-advance` and either applies / relays / queues -- the divergence
   only surfaces later, in `ConflictReviewService` on the server.
2. **Automatic merge for commutative operations.** Aggregate counters
   and cumulative-sum fields can safely merge by sum; today every
   collision goes to human review.
3. **A vocabulary for "merge mode"** on a per-entity-type basis. The
   plan.md Section 5.5 anticipates this but no ADR commits to it.
4. **Provenance when a merge happens.** The journal doesn't carry a
   "merged-from-operations" linkage so the audit trail can't tell a
   reviewer "this row is the sum of three peer deliveries".

The post-Phase-6 P2P audit (2026-12-24) flagged this as gap #4.
Scope: devices behind WAN-partitioned / LAN-intact and
edge-server-down / P2P-only operation. Central DHIS2 **remains
authoritative** -- any merge protocol runs at the edge and must not
pretend to override central's final state.

## Decision

**Adopt a three-class merge policy, dispatched per operation
`entityType`, applied at the edge server when peer operations arrive
with competing clientOperationId lineage.** Each class carries an
explicit on-the-wire signal + a deterministic reconcile rule.

### 3 merge classes

| Class | Entity types (initial) | Rule | Example |
|---|---|---|---|
| **LWW** (last-write-wins) | `TRACKED_ENTITY_ATTRIBUTE`, `ENROLLMENT`, `EVENT` metadata fields | newer `clientTimestamp` wins; loser recorded in `ConflictReviewService` with role=HISTORIC | nurse A edits patient address at 09:12; nurse B edits same field at 09:13 -> B wins, A visible in history |
| **COMMUTATIVE** (auto-sum) | `AGGREGATE_DATA_VALUE` where `valueType IN (INTEGER, INTEGER_ZERO_OR_POSITIVE, NUMBER)` AND `aggregationType IN (SUM, COUNT)` | numeric sum of all peer deliveries with same `(dataSet, orgUnit, period, dataElement, coc)` key; audit row carries each contributor | two devices both report 14 immunisations today -> stored as 14 + 14, not overwritten |
| **MANUAL** (fallback, current behaviour) | everything else, including `AGGREGATE_DATA_VALUE` with text / bool / option-set types, `RELATIONSHIP`, `DATASET_COMPLETION` | all divergent writes land in `ConflictReviewService`, operator picks winner | two devices claim different diagnosis codes for the same event -> human review |

Default class per `OperationJournalEntry.EntityType` lives in a new
`merge_policy` table seeded by V139 migration. Operators can override
per-entity-type via admin UI but not per-row; rules are declarative.

### Wire protocol -- DPP control.merge-hint

DPP/1 gains a new optional envelope header:

```json
{
  "resource": "journal" | "workflow",
  "action":   "write" | "run-advance",
  "payload":  { ... },
  "mergeHint": {
    "class":            "LWW" | "COMMUTATIVE" | "MANUAL",
    "logicalKey":       "<stable key for divergence detection>",
    "clientTimestamp":  "<ISO-8601>",
    "prevRevision":     "<optional vector-clock-ish token>"
  }
}
```

- `logicalKey` is the dedup key for divergence detection -- e.g.
  `AGGREGATE:ds1:ouFac1:202612:dePatients:cocDefault` for aggregate,
  `TRACKER_EVENT:event-abc123:dataElement-xyz` for a tracker event
  data value. Different from `operationId` (which identifies one
  specific write); the logical key says "these two operations are
  trying to set the same field".
- `clientTimestamp` is the **device's** timestamp at write time (not
  carrier delivery time). Tie-break order when timestamps collide:
  `(clientTimestamp, carrier deviceId lex)`. Devices SHOULD NTP-sync;
  LWW with large clock drift is an operator problem flagged in the
  admin UI.
- `prevRevision` is optional and only populated by devices that
  snapshotted the object before editing. Carries an integer bumped on
  every commit of the same `logicalKey`. If two peers both edit
  `revision=5` and ship `revision=6`, that's unambiguous divergence
  regardless of timestamp order. Useful for text-field edits where
  LWW would silently clobber.

Backward compatibility: `mergeHint` is optional. Pre-ADR-0042 peers
and operations continue to work -- they fall through to the current
CONFLICT_REVIEW behaviour, same as the MANUAL class.

### Server-side detection + apply

`PeerOperationsController.ingestPeerOperation()` (already lands peer
operations into the journal post-Phase-6-PR-#10) gains a pre-insert
merge-policy step:

```
1. Classify the incoming operation's logical key.
2. If class == LWW:
     a. Look up the existing row for logicalKey.
     b. If existing.clientTimestamp >= incoming.clientTimestamp:
          discard incoming; stamp loser as CENTRAL_DIVERGED + record
          historical row link.
     c. Else: insert incoming; stamp previous head as CENTRAL_DIVERGED.
3. If class == COMMUTATIVE:
     a. Look up existing summed value for logicalKey.
     b. Insert new journal entry with payload.value += incoming.value.
     c. Record both source operationIds in merge_provenance.
4. If class == MANUAL (default):
     a. Insert as PENDING.
     b. Flag for ConflictReviewService.
```

### New tables (V139 migration)

- `merge_policy (entity_type TEXT PRIMARY KEY, merge_class TEXT NOT NULL CHECK (merge_class IN ('LWW','COMMUTATIVE','MANUAL')), applies_filter JSONB, updated_at TIMESTAMPTZ)`
- `merge_provenance (merged_operation_id UUID PRIMARY KEY REFERENCES operation_journal(operation_id), source_operation_id UUID NOT NULL REFERENCES operation_journal(operation_id), contribution_json JSONB, merged_at TIMESTAMPTZ NOT NULL DEFAULT now())`
- `historic_divergence (logical_key TEXT, operation_id UUID REFERENCES operation_journal(operation_id), displaced_at TIMESTAMPTZ, displaced_by_operation_id UUID REFERENCES operation_journal(operation_id), UNIQUE (logical_key, operation_id))`

### Admin UI

Two new screens under `server/admin-ui/src/screens/sync/`:

1. **Merge policy** -- per entity type / per filter: show current class,
   allow override. Default seed matches the table above.
2. **Merge provenance drawer** -- when the operator clicks an
   operation in the Conflicts screen, show the merge-provenance graph:
   which operations contributed, their carrier deviceIds, their
   clientTimestamps. Bills itself as "merged from" rather than
   "conflict with" when the class was COMMUTATIVE.

## Consequences

### Positive

- **Fewer human reviews.** Aggregate counters merge automatically for
  the common pilot case (two devices both reporting weekly tallies).
- **Deterministic, documented behaviour.** Devices know before they
  send whether their edit will be auto-merged, auto-lost, or queued
  for review. Admin UI surfaces the class per entity type.
- **Audit trail integrity preserved.** `historic_divergence` +
  `merge_provenance` mean every merge or displacement is traceable.
  NFR-21 audit chain requirement continues to hold.
- **Backward compatible.** Pre-ADR-0042 peers continue to work with
  MANUAL fallback. No breaking change to DPP/1 wire.
- **Central DHIS2 authority unchanged.** All merges happen at the
  edge; the resulting row drains to central under the standard import
  semantics. Central remains the ultimate authority and can still
  reject.

### Negative

- **Clock trust required for LWW.** Devices with large NTP skew will
  produce surprising orderings. Mitigation: `ClockDriftBanner` in
  admin UI (ADR adjacent) flags devices > 30s off; LWW operations
  from flagged devices get an extra `clock_skew_warning` in the
  provenance row.
- **No vector-clock guarantees.** `prevRevision` is a best-effort
  optimistic-concurrency token, not a full vector clock. Two devices
  can both carry `revision=5 -> revision=6` edits concurrently. In
  that case LWW falls back to timestamp order; COMMUTATIVE still sums.
  Operators who need strong causal ordering for a specific field
  should set it to MANUAL via override.
- **Schema growth.** Three new tables; moderate size. Mitigated by the
  same retention policy that already prunes `operation_journal`.
- **Testing surface expands.** Every entity type needs a merge-class
  decision + test. Phased rollout (see below) keeps this bounded.

### Explicit non-goals

- **Not a CRDT.** We do not promise full convergence under arbitrary
  concurrent edits on arbitrary types. Only the three classes above.
- **Not a replacement for central DHIS2.** Edge merges are advisory;
  central's import semantics still rule.
- **Not an alternative to operator review.** MANUAL class is first-
  class and the fallback for everything we can't safely auto-merge.
- **Not a sync algorithm.** Merge happens on ingest of peer operations
  that have already crossed the wire; the delivery semantics
  (ADR-0038 DPP/1) are unchanged.

## Phased rollout

| Phase | Scope | Exit |
|---|---|---|
| **A** | V139 migration + `merge_policy` seed (every entity type default = MANUAL). No behaviour change on the wire. | Tables exist, admin screen shows the default classes, server tests 2 945+ green |
| **B** | `PeerOperationsController` dispatcher + MANUAL path unchanged + LWW path for `TRACKED_ENTITY_ATTRIBUTE`, `ENROLLMENT`, `EVENT`. `mergeHint` ingestion server-side. | LWW tests cover (a) incoming newer displaces existing, (b) incoming older discarded, (c) `historic_divergence` row created |
| **C** | COMMUTATIVE path for aggregate counters. `merge_provenance` writes. Admin UI "merged from" drawer. | Two-peer concurrent aggregate test sums correctly; provenance drawer renders |
| **D** | Client-side: PWA + Android emit `mergeHint` on `journal.write` + `workflow.run-advance` with class picked per entity type. Capacitor inherits. | DPP end-to-end tests assert `mergeHint` presence on real payloads |
| **E** | Admin UI "merge policy" screen for per-entity-type overrides. Audit event `MERGE_POLICY_CHANGED` on each update. | Admin-UI tests + a server policy-change audit test |

Phase A is reversible by a single migration (drop the three tables).
Each later phase adds behaviour; none remove prior behaviour.
Pilot operators keep MANUAL as the default until they're comfortable
with LWW + COMMUTATIVE semantics on real data.

## Open questions (resolve before Phase B starts)

1. **Clock skew handling.** Is the 30s threshold for `clock_skew_warning` right? Pilot evidence needed.
2. **Vector-clock upgrade.** Is `prevRevision` enough, or do we invest in a per-entity vector clock in Phase C? Defer.
3. **Admin override granularity.** Per-entity-type is simple; do we need per-dataset or per-program-stage? Start with per-entity-type, extend when a pilot asks.
4. **Central push shape.** When a COMMUTATIVE-merged operation drains to central, do we push the single summed value or the N contributing values? Start with the summed value (one DHIS2 import), record the sources in `merge_provenance` for audit.

## Reference implementation

Phase A alone (tables + seed + admin read-only view): estimated 1 PR
~400 LOC server-side + ~300 LOC admin-ui + 6 new tests.

Phase B through E each roughly comparable; total ADR-0042 scope spans
5 PRs over 2-3 iteration cycles.

Not scheduled yet -- this ADR records the design so the choice is on
paper before code. Scheduling is a separate decision.
