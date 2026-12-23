# DER-ENGINE Implementation Gaps -- Plan

**Scope:** 9 confirmed gaps across Tracker import, retrieval, async processing,
deletion semantics, program-rule actions and aggregate validation expressions.
**Branch:** `feat/der-engine-gaps`
**Plan date:** 2026-12-21
**Target coverage:** 100% of the items enumerated below.

> Pair this plan with the audit report
> `docs/DER_Admin_UI_UX_Audit_2026-12-18.md` (UI) and the design baselines in
> `docs/*.md`. This is the **server-side** gap plan.

---

## Dependency graph

```
  #1 Tracker combined-payload import
        ↓ (unlocks nested shape for)
  #5 Tracker deletion via import API
  #7 Auto CREATEEVENT (benefits by nesting created events)

  #4 Async Tracker import
        <- improved by #1 (more object types -> richer progress)

  #2 Enrolment retrieval          -- independent
  #3 Relationship retrieval       -- independent
  #6 Aggregate deletion           -- independent
  #8 Extended program-rule actions -- independent, per-action
  #9 Extended validation expressions -- independent, per-token-type
```

## Delivery order (phased, lowest risk first)

| Phase | Gap | Rationale |
|-------|-----|-----------|
| 1A | **#6** Aggregate deletion | Smallest surface area, isolated to one controller, no schema change |
| 1B | **#2** Enrolment retrieval | Existing repo supports most queries -- extend list filters + ACL |
| 1C | **#3** Relationship retrieval | Add `/api/tracker/relationships` route alias over existing controller |
| 2A | **#1** Tracker combined-payload import | Prerequisite for #5 + #7 full behaviour; additive schema (old shape still works) |
| 2B | **#5** Tracker deletion via import API | Needs #1 so deletion payloads can span all tracker object types |
| 3A | **#7** Auto CREATEEVENT | Flip the suggestion into real event creation + dedupe |
| 3B | **#4** Async Tracker import | Introduce background executor; depends on #1's object taxonomy |
| 3C | **#8** Program-rule action coverage | Per-action, incremental |
| 3D | **#9** Validation expression coverage | Per-token-type, incremental |

---

## Gap-by-gap plan

Each entry below lists the current state, the concrete target behaviour, the
files that need to change, the migrations required, the test coverage that
will land alongside, and the exit criteria that prove "100%".

### #1 · Tracker combined-payload import

**Current.** `POST /api/tracker` only accepts `{ events: [...] }`. The
`TrackerRequest` record in
`server/src/main/java/ug/ac/mak/der/dhis2emulator/EventsController.java`
(lines 333-345) has no field for tracked entities, enrolments, or
relationships, and no way to nest one inside another.

**Target.** Accept the modern DHIS2 2.44 Tracker bundle shape:

```json
{
  "trackedEntities": [{
    "trackedEntity": "<uid>",
    "trackedEntityType": "<uid>",
    "orgUnit": "<uid>",
    "attributes": [{ "attribute": "<uid>", "value": "..." }],
    "enrollments": [{
      "enrollment": "<uid>",
      "program": "<uid>",
      "enrollmentDate": "...",
      "status": "ACTIVE",
      "events": [{
        "event": "<uid>",
        "programStage": "<uid>",
        "occurredAt": "...",
        "dataValues": [{ "dataElement": "<uid>", "value": "..." }]
      }]
    }]
  }],
  "events": [...],
  "enrollments": [...],
  "relationships": [...]
}
```

Any top-level array (`trackedEntities`, `enrollments`, `events`,
`relationships`) must be accepted independently **or** combined. Nested arrays
inside tracked entities and enrolments must be flattened and routed to the
correct service, with cross-object references (`enrollment.trackedEntity`,
`event.enrollment`) back-filled from the nesting context.

**Files to change.**
- `EventsController.java` -- expand `TrackerRequest`; split dispatch.
- *New* `TrackerImportCoordinator` (service) -- flattens the nested payload,
  validates referential consistency, routes each row to the respective
  service, aggregates per-object conflict reports.
- `TrackedEntityService` / `EnrollmentService` / `EventService` /
  `RelationshipService` -- expose `importOne(...)` that the coordinator calls.
- Existing `EventService.submit()` kept and wired for the flat `events`
  path (back-compat).

**Schema / migration.** None. All target objects already have tables
(`tracked_entity`, `enrollment`, `program_stage_event`,
`tracker_relationship`).

**Tests (landing with the change).**
- JSON fixtures of every DHIS2 2.44 combined-payload shape.
- Round-trip test: POST bundle -> read back each object through the
  corresponding GET endpoint, confirm identity.
- Mixed import strategy test (bundle contains some new + some updated
  objects).
- Rejection test for payloads with inconsistent references (enrolment
  carrying `trackedEntity: X` nested under TEI with id `Y`).

**Exit criteria.** The DHIS2 Capture app can POST a full nested bundle from a
tracker programme without a client-side flattening shim, and every object
returns via the respective GET endpoint with the same UID. Flat `events` POST
still works unchanged.

---

### #2 · Enrolment retrieval

**Current.**
`EnrollmentController.list()` in
`server/.../workflows/tracker/web/EnrollmentController.java` supports
`teiUid` or `programUid` filters and returns `{ enrollments: [...] }` with a
plain `limit` (no DHIS2 pager wrapper, no ACL, no sort, no soft-delete
hiding).

**Target.** Match DHIS2 2.44 `/api/tracker/enrollments` behaviour:

- Filters: `program`, `programStatus` (`ACTIVE | COMPLETED | CANCELLED`),
  `enrollmentDate` range, `incidentDate` range, `orgUnit` (plus
  `ouMode=SELECTED | CHILDREN | DESCENDANTS | ALL | ACCESSIBLE`),
  `trackedEntity`, `followUp`.
- Pager: `{ pager: { page, pageSize, pageCount, total }, enrollments: [...] }`.
  Default `pageSize=50`, max 500.
- Sorting: `order=enrollmentDate:desc` style, any indexed field.
- ACL: cross-check `edge_user_program_access` + `edge_user_orgunit_access`;
  rows the caller is not authorised to see are excluded (not 403'd).
- Soft-deleted rows excluded by default; `includeDeleted=true` opts in.
- DER-specific `/edge-api/v1/tracker/enrollments` keeps its existing contract
  (admin UI uses it); the new `/api/tracker/enrollments` is a DHIS2-shape
  route that shares the same repository calls.

**Files to change.**
- `EnrollmentController.java` -- add `/api/tracker/enrollments` route + new
  query params + pager wrapping + ACL check.
- `EnrollmentRepository.java` -- extend `findBy(...)` with the new filters +
  `offset / limit`.
- *New* `EnrollmentAccessChecker` service -- wraps the existing ACL helpers.

**Tests.**
- One scenario per filter (program, programStatus, date ranges, ouMode).
- Pager correctness at page boundaries.
- ACL: user A sees only their programme/OU rows; user B sees others.
- `includeDeleted=true` surfaces soft-deleted rows.

**Exit criteria.** DHIS2 Capture's Tracker list view loads directly against
DER without any shim, pagination navigates cleanly, and ACL-enforced users
see only their rows.

---

### #3 · Relationship retrieval

**Current.** `TrackerRelationshipController` at
`/edge-api/v1/tracker/relationships` requires `entityType` + `entityUid` and
returns a cursor-paginated `{ relationships, nextCursor }`. There is no
`/api/tracker/relationships` route for DHIS2 apps.

**Target.** Mirror DHIS2 2.44 `/api/tracker/relationships`:

- Filters: `trackedEntity`, `enrollment`, `event`, `relationshipType`,
  `direction=from | to | both`, `created` and `lastUpdated` ranges.
- Pager envelope (same shape as enrolments above).
- ACL: both sides of the relationship must be accessible; otherwise the row
  is excluded.
- `includeDeleted=true` opt-in.

**Files to change.**
- `TrackerRelationshipController.java` -- add DHIS2-shape route + new
  parameters + pager envelope + ACL.
- `TrackerRelationshipRepository.java` -- extend the query with the new
  filters.

**Tests.**
- Each filter in isolation + combinations (direction x relationshipType).
- ACL: both-ends check.
- Pager correctness.

**Exit criteria.** DHIS2 web apps can list relationships by TEI / enrolment
/ event using their native URLs with no adapter code.

---

### #4 · Asynchronous Tracker import

**Current.** `POST /api/tracker?async=true` inserts a RUNNING job row then
calls the importer inline on the request thread, flips the row to
COMPLETED, and returns 202. "Async" is a lie -- the client still waits.

**Target.** Real background execution:

- A persistent queue (`tracker_import_job`) with states `QUEUED -> RUNNING
  -> COMPLETED | FAILED | CANCELLED`, created at request time, picked up by
  a background executor.
- `TrackerImportExecutor` worker (Quartz job already registered in
  `SchedulerConfig`; new job ingests queued rows in FIFO order).
- Progress reporting at object-type granularity (`trackedEntities
  12/100`, `enrollments 3/50`, etc.) written to the job row.
- `DELETE /api/tracker/jobs/{id}` cancels a QUEUED or RUNNING job.
- Report persisted to `tracker_import_report` for retrieval long after
  the HTTP response; trim rows older than 30 days on housekeeping.

**Files to change.**
- `EventsController.postTracker()` -- persist a QUEUED row and return 202
  immediately. Do NOT call the importer inline.
- *New* `TrackerImportExecutor` -- Quartz job that polls for QUEUED, locks a
  row, delegates to `TrackerImportCoordinator` (#1), updates the row as it
  goes.
- `TrackerJobsController` -- new DELETE action + extended GET report.
- *New* V-series Flyway migration adding `tracker_import_job_queue` and
  `tracker_import_report` tables (plus the state ENUM extension).

**Tests.**
- Submit async, assert 202 arrives before the import completes
  (measure response-time vs. job-done).
- Poll job status until COMPLETED; retrieve report; assert contents.
- Cancel a QUEUED job; verify it never runs.
- Cancel a RUNNING job; verify it stops at the next object boundary.
- Failure case: a payload that will break mid-flight marks row FAILED with
  the conflict list intact.

**Exit criteria.** `GET /api/tracker/jobs/{id}` tracks real-time progress
and the HTTP response for the original POST does NOT block on import
completion.

---

### #5 · Tracker deletion via import API

**Current.** `DELETE /api/events/{id}` and
`DELETE /edge-api/v1/tracker/enrollments/{uid}` enqueue tombstones to the
operation journal. There is no `POST /api/tracker?importStrategy=DELETE`.

**Target.** Accept the DHIS2 2.44 delete-by-import shape. The importer
inspects `importStrategy` (`CREATE | UPDATE | CREATE_AND_UPDATE | DELETE`)
and for `DELETE` routes each top-level object through the matching
service's delete path (soft-delete + tombstone journal entry).

- Cascade semantics: deleting a tracked entity deletes its enrolments
  and events (matches DHIS2).
- Relationships referencing a deleted entity are removed.
- Delete-count accounting in the import report (`importCount.deleted`).
- Every deletion emits an audit event `TRACKER_IMPORT_DELETED` carrying
  the originating import-job id so the chain is auditable.

**Files to change.**
- `TrackerImportCoordinator` (from #1) -- add `DELETE` branch.
- `TrackedEntityService.delete(uid)`, `EnrollmentService.delete(uid)`,
  `EventService.delete(uid)` (lifted and generalised from the existing
  per-type DELETE controllers).
- `TrackerRelationshipService.delete(uid)` -- new.

**Tests.**
- Delete a tracked entity with 2 enrolments / 5 events / 1 relationship;
  assert all are tombstoned.
- Delete only an enrolment; TEI survives, events + relationships cascade.
- Attempting to delete a non-existent object is reported as `WARNING` in
  the conflict list (DHIS2 parity), not a 4xx.

**Exit criteria.** The DHIS2 Capture app's "delete tracked entity" flow
works against DER through the import API with cascading tombstones and
correct accounting.

---

### #6 · Aggregate deletion in dataValueSet import

**Current.** `DataValueSetsController.summary()` hard-codes `deleted: 0`.
No path in the import pipeline treats blank-value rows as deletions.

**Target.** Match DHIS2 2.44 semantics: a `dataValueSet` row with an
empty / null `value` and `comment` AND no stored state signals deletion
of the matching (dataElement, period, orgUnit, COC, AOC) tuple. The
row is hard-deleted from `data_value`, counted in
`importCount.deleted`, and a journal tombstone is produced for drain.

**Files to change.**
- `DataValueSetsController` -- in the import loop, detect blank-value rows
  and call `dataValueService.delete(deTuple)`.
- `DataValueService.delete(...)` -- new method; hard delete + tombstone.
- `importSummary()` -- count real deletions.

**Tests.**
- Submit a mixed set (10 writes, 3 blanks); assert `imported: 10`,
  `deleted: 3`.
- Blank-value row for a non-existent cell -> counted as `ignored` with the
  reason `NOT_FOUND`.
- Tombstone enqueued on the operation journal for every real delete.

**Exit criteria.** Any DHIS2 dataValueSet import that includes delete rows
produces exactly as many hard deletions as DHIS2 would, and the delta
reaches central on the next drain cycle.

---

### #7 · Automatic CREATEEVENT program-rule action

**Current.** `ProgramRuleEvaluator.createEventIssue()` (lines 486-507 of
`ProgramRuleEvaluator.java`) emits an INFO issue carrying the target
program-stage UID; it does NOT create the event. Clients have to react to
the issue manually.

**Target.** When a rule with action CREATEEVENT fires, the evaluator
creates and persists an event:

- Generated UID, `enrollment = <contextEnrollment>`,
  `programStage = <actionPayload.programStage>`,
  `occurredAt = <now>`, `status = ACTIVE`.
- Default data values from the action payload (when provided) are
  applied.
- An audit record links the event to the rule and the triggering
  contribution.
- **Dedupe:** the same rule firing for the same (enrolment, programStage)
  twice does not create a second event. Idempotency key:
  `rule_uid + enrollment_uid + program_stage_uid`.
- A follow-up issue of class `INFO` is still emitted so the operator sees
  that the rule generated an event (same channel as other rule cues).

**Files to change.**
- `ProgramRuleEvaluator.createEventIssue()` -- becomes a wrapper around
  `EventService.create(newEventFrom(action))`.
- *New* `ProgramRuleCreatedEventRepository` -- tracks the dedupe key.
- *New* Flyway migration for `program_rule_created_event` idempotency
  table.

**Tests.**
- Rule fires once -> event created.
- Rule fires twice with same context -> one event still, second call
  returns the existing UID.
- Rule fires in different contexts (different enrolment) -> two separate
  events.
- Event auto-created on DER reaches central via the normal drain path.

**Exit criteria.** All CREATEEVENT rules persist real events with no
client involvement, and repeated rule firings for the same context never
double-create.

---

### #8 · Additional program-rule actions

**Current.** Seven actions implemented
(SHOWERROR, SHOWWARNING, SHOWERRORONCOMPLETE, WARNINGONCOMPLETE,
SETMANDATORYFIELD, HIDEFIELD / HIDESECTION, ASSIGN, CREATEEVENT,
DISPLAYTEXT, DISPLAYKEYVALUEPAIR). Everything else silently returns null.

**Target.** Complete DHIS2 2.44 action catalogue:

| Action | Behaviour |
|---|---|
| `SENDMESSAGE` | Enqueue a device-messaging message on the matching channel using the action's `messageUid` for template lookup + context substitution |
| `SCHEDULEMESSAGE` | Same as SENDMESSAGE, but drops a row into `scheduled_message` for a Quartz worker to emit at `scheduledAt` |
| `HIDEOPTION` | Emit INFO cue `PROGRAM_RULE_HIDE_OPTION` so Capture / Data Entry drop the option from the picker |
| `HIDEOPTIONGROUP` | Same, group-level |
| `HIDEPROGRAMSTAGE` | Emit INFO cue |
| `SHOWOPTIONGROUP` | Explicit show (counterpart to HIDE) |
| `WARNONCOMPLETION_ON_FIELD` | Emit WARNING tied to the specific field UID at completion time |
| `CREATETASK` (DHIS2 >= 2.45) | Guard behind capability flag; no-op when disabled |

**Files to change.**
- `ProgramRuleEvaluator` -- route each action to its handler.
- *New* `ProgramRuleActionDispatcher` that keeps the switch narrow.
- `DeviceMessagingService` -- expose `enqueue(templatedMessage)` for
  SENDMESSAGE.
- *New* `scheduled_message` table + Flyway migration + Quartz worker.

**Tests.**
- Per-action unit test asserting the right side-effect (message enqueued,
  row inserted in `scheduled_message`, INFO cue surfaced, etc.).
- Capability-flag off: CREATETASK silently ignored.

**Exit criteria.** Every DHIS2-defined action either executes end-to-end
or emits a consistent cue the capture surface already handles. No
silent `null` paths remain.

---

### #9 · Aggregate validation expression coverage

**Current.** `ValidationRuleEvaluator` supports `#{dataElement}` and
`#{dataElement.coc}` operands, `+ - * /`, the binary comparison
operators, and missing-value strategies. Any expression that references
indicators, program indicators, org-unit groups, reporting rates, or
uses statistical functions is marked DEFERRED.

**Target.** Native evaluation of every token the DER's locally-mirrored
metadata can resolve:

| Token | Approach |
|---|---|
| `I{indicator}` | Parse indicator formula -> recursive evaluate (indicators are themselves `#{...}` compositions) |
| `A{programIndicator}` | Program-indicator evaluator over local tracker data (SQL-level aggregation against `program_stage_event`) |
| `OUG{ouGroup}` | Membership check against mirrored `organisation_unit_group_membership` |
| `R{reportingRate.*}` | Compute from `dataset_completion_registration` + expected form counts |
| Functions: `if`, `isNull`, `isNotNull`, `firstNonNull`, `greatest`, `least`, `log`, `log10`, `avg`, `stdDev`, `median`, `percentileCont` | Hand-rolled in `ExpressionFunctionTable` (one file, one function per entry) |
| DHIS2-style modifiers (`#{de}.aggregationType=SUM`, `period=LAST_3_MONTHS`) | Resolve the period window locally, aggregate the matching data |

**Files to change.**
- `ValidationRuleEvaluator` -- replace the DEFERRED fall-through with a
  pluggable `ExpressionResolver` list; add resolvers per token type.
- *New* `IndicatorExpressionResolver`, `ProgramIndicatorResolver`,
  `OuGroupResolver`, `ReportingRateResolver`.
- *New* `ExpressionFunctionTable` for the statistical functions.

**Tests.**
- A known-good DHIS2 rule set (from the reference 2.43 install) exported
  to JSON fixtures; assert DER produces the same violation list central
  would.
- Per-token regression tests (one per operator / function / modifier).
- DEFERRED set should drop to zero on the fixture.

**Exit criteria.** Submitting a dataValueSet with a rule set from DHIS2
2.43 produces an identical violation outcome compared to posting the
same set to a reference DHIS2 instance.

---

## Operational notes

- **Branching.** All work lands on `feat/der-engine-gaps`; per-gap
  commits keyed to the item number (`feat(server): gap-#N ...`).
- **Migrations.** Each new Flyway migration follows the existing
  `VNNNN__description.sql` convention, strictly append-only. No existing
  migration is altered.
- **DHIS2 parity probes.** Every gap closure adds a row to
  `docs/interfaces/01-dhis2-compatibility.md` recording the DHIS2
  endpoint / behaviour now covered, the DER controller that handles it,
  and the matching test.
- **Metrics.** Three new counters land with #4:
  `tracker_import_jobs_queued_total`,
  `tracker_import_jobs_failed_total`,
  `tracker_import_duration_seconds_bucket`. Wired into the existing
  Prometheus registry.
- **Back-compat.** Nothing in this plan changes existing endpoint
  contracts; every change is additive. Old shapes (flat `events`,
  `DELETE /api/events/{id}`) remain accepted.

---

## Rollout checklist per gap

For each gap, the delivery sequence is:

1. Flyway migration (if any) + domain model
2. Repository extensions + unit tests
3. Service layer (import coordinator / resolver / dispatcher) + tests
4. Controller route + integration tests
5. DHIS2 app smoke test against a running DER instance
6. `docs/interfaces/01-dhis2-compatibility.md` row added
7. Metric wired (where applicable)
8. Commit + push + PR

No gap is considered "done" until steps 1-8 are all through.
