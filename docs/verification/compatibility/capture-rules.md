# Capture program rules (FR-05-06)

The following coverage applies to DER web Capture for event forms, Tracker stage forms and event sheets. It assumes the current program, stage and option metadata have been mirrored. The reference for comparison is DHIS2 2.43. These tests use fixtures and do not certify complete server parity.

| Action | Local behaviour | Boundary |
| --- | --- | --- |
| HIDEOPTION | Filter by option UID for the target field. | Stored values use option codes. A restricted saved value remains visible for review. |
| HIDEOPTIONGROUP | Remove members of each active group. | Requires resolved member UIDs. |
| SHOWOPTIONGROUP | Combine the members of active show groups and apply explicit hides last. | Missing or malformed membership produces a rule issue. |
| DISPLAYTEXT, DISPLAYKEYVALUEPAIR | Present advisory text and evaluated values in the form or sheet status tooltip. | Only expressions understood by the local evaluator are rendered. Custom widget placement is outside this implementation. |
| CREATEEVENT | Display the suggested stage and instructions, consistent with ProgramRuleEvaluator. | No automatic creation, scheduling or persistence. Re-evaluation can run on every edit. |

Only unscoped rules and rules for the active stage run. Option visibility affects the available UI choices. It does not enforce server permissions or reject pasted or imported values. Inspect the rule issues when metadata is incomplete.

## Verification

From client, run `npx vitest run optionRules ruleEngine rules.test edgeApi.test` and `npm run build`. Before claiming interoperability, compare a mirrored program with the reference Capture app, including multiple active groups, switching stages, restoring saved values and repeating these operations during a WAN outage.

## Separate server limitations

At cd265e35, EventsController processes asynchronous Tracker imports inline and TrackerJobsController exposes their reports. AppShellEmptySurfacesController returns empty lists for the compatible Tracker enrolment and relationship routes. Native enrolment operations use a separate controller. Neither the job envelope nor an empty HTTP success response demonstrates full Tracker compatibility.

## Stage visibility and enrolment context

Web Capture evaluates HIDEPROGRAMSTAGE when loading a Tracker record and
editing an event. A hidden stage with no events is removed from the stage
rail. Previously saved events remain available; adding an event to an
actively hidden stage is disabled. The evaluator accepts TEI attributes
and previous/newest event values from the same enrolment. Missing context
is reported as an issue, including for negated hasValue expressions.
The stage visibility snapshot uses the newest recorded event and its
stage; cross-program data access and server enforcement are not certified
by these client tests. See stageRules.test.ts.

## Durable event import jobs

POST /api/tracker?async=true persists the event request and returns HTTP
202 before invoking the event service. V136 preserves unfinished
requests; the scheduled worker claims one with a PostgreSQL row lock
(SKIP LOCKED) and commits the local event writes and terminal report
together. A crash before commit releases the claim. Polling requires
the submitting identity. Completed/failed requests are cleared and
terminal reports follow the existing retention policy. Legacy jobs
without requests are marked failed with recovery instructions.

The queue is for the existing event-only import contract. Nonempty
trackedEntities, enrollments and relationships arrays are rejected rather
than silently dropped. Generic DHIS2 UID import and full Tracker bundle
semantics remain outside this path. Verify with EventsControllerTest,
TrackerImportWorkerTest and TrackerJobsControllerTest; process-kill
recovery and multi-worker PostgreSQL integration still require testing.

## Local Tracker subresource reads

GET /api/tracker/enrollments and /api/tracker/relationships (including
single-record UID paths) now read persisted native records rather than
empty mock responses. Reads are limited to the effective assigned OU;
both endpoints of a relationship must be visible. Deleted and DER-only
relationships are excluded. Basic filters, field projection and paged
collections are supported. Unsupported list filters fail explicitly.

This is a subset of DHIS2 v2.43 retrieval: nested resource expansion,
descendant OU selection, full DHIS2 sharing policy and all query
parameters are not certified. The API matrix's NATIVE designation
describes the implementation route, not comprehensive parity.
TrackerSubresourceControllerTest exercises filters/projection and
out-of-scope access; live reference comparisons are pending.

## DHIS2 v2.43 reference boundaries and remaining work

References reviewed:
- https://docs.dhis2.org/en/develop/using-the-api/dhis-core-version-243/metadata.html
- https://docs.dhis2.org/en/develop/using-the-api/dhis-core-version-243/tracker.html

| Capability | Reference behaviour and remaining DER work |
| --- | --- |
| CREATEEVENT | Creates an event in the current enrolment and optionally supplies target data values. The reference Tracker importer does not run this action. DER currently emits advice; an idempotent persisted creation path with target-stage field validation is still needed. |
| HIDEPROGRAMSTAGE | Prevents creating new events in the target stage. DER web Capture now applies the visibility/add-event constraint; reference testing is still needed. |
| SENDMESSAGE | Uses the referenced notification template; server-side processing must resolve the authorised recipient and channel. DER does not yet provide notification-template delivery. |
| SCHEDULEMESSAGE | Uses a date-valued expression to schedule template delivery. DER has no equivalent durable notification scheduler or transport integration yet. |
| Cross-program rules | Standard event variable sources are scoped to the current program/enrolment. Reading another enrolment's data would be a DER extension requiring an explicit metadata contract, access checks, conflict handling and separate evaluation. Do not label cross-program reads as standard DHIS2 rule parity. |
| Tracker async | Durable local event-only import is implemented. Other Tracker import object types and live restart/recovery tests remain outstanding. |
| Enrolment/relationship retrieval | Local collection and UID reads are implemented with the single-OU scope. Complete fields/filter/permission parity and live reference comparisons remain outstanding. |

### Verification on the feature branch

- Java 21 / Maven 3.9.9: full Maven test run passed, 2,879 tests, zero failures, errors or skips, including TrackerImportWorkerTest, EventsControllerTest, TrackerJobsControllerTest and TrackerSubresourceControllerTest.
- Capture test suite: 690 tests passed across 64 files; production build passed.
- Register and structural checks: 27 register checks passed; 17 critical files and 54 screens validated.
- No live PostgreSQL process-crash or reference DHIS2 end-to-end run was performed. The unit/HTTP-slice tests are not evidence of those guarantees.
