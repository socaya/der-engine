# DER -- DHIS2 Edge Runtime: System Documentation

**Project:** Design and Implementation of a Conflict-Aware Edge Synchronisation Runtime for Offline-First Distributed DHIS2 Workflows
**Research context:** MSc DCSE, Makerere University · Plan B research artefact
**DHIS2 reference range:** 2.41 - 2.44+ (compatibility engine auto-routes per version, ADR-0006)
**Repository:** [github.com/socaya/der-engine](https://github.com/socaya/der-engine)

> The single authoritative human-readable manual for DER, per the restructuring plan at `development/restructuring-plan.md` section 9. Supporting materials (figures, specifications, ADRs, evidence, Phase-1 migration matrices) live under `docs/` and are linked from the chapters below.

---

## 1. Introduction, research objectives, scope and limitations

DER is a research prototype that lets a Local Area Network keep running DHIS2 workflows when the Wide Area Network goes dark. It emulates DHIS2's `/api/*` surface at every clinic, speaks the DHIS2 shape to standard DHIS2 apps and devices, journals every change, resolves conflicts explicitly, drains back to a central DHIS2 installation when connectivity returns, and pulls data back the other way to reconcile.

**Scope**: conflict-aware offline-first distributed workflows across aggregate, Event and Tracker data; WAN-partitioned/LAN-intact operation; edge-server-down/P2P-only operation (ADR-0041).

**Explicit non-goals**: DER is not a DHIS2 fork, not a replacement for central DHIS2, not a certified clinical system. See `docs/proposal/` for the research protocol framing.

**Supporting references**
- Original proposal and research objectives -- `docs/proposal/`
- Full architecture decision log -- `docs/architecture/decisions/` (42 ADRs at the time of this consolidation)

## 2. Functional and non-functional requirements, stable IDs

FR and NFR registers are authoritative under `docs/requirements/`:

- `docs/requirements/functional-requirements.md` -- FR-01 -> FR-18
- `docs/requirements/non-functional-requirements.md` -- NFR-01 -> NFR-35
- `docs/requirements/traceability-matrix.csv` -- per-requirement status + source anchors

The NFR scenario specifications (NFR-05, 07, 14, 30, 31 plus the compatibility / concurrency / performance / recovery / security NFR suites) live at `docs/specifications/nfr/` and are executed under `server/src/test/java/ug/ac/mak/der/nfr/`.

## 3. Architecture, deployment topology, component boundaries and decisions

**Component boundary diagram** -- each edge runtime is a single Spring Boot process with an embedded admin UI; devices mount the client PWA; central DHIS2 remains authoritative upstream:

```
  Central DHIS2 (authoritative; Web API 2.41-2.44+)
         ▲
         │  bulk + unit sync, drain + pull
         ▼
  DER Server (edge, one per site)  <-->  Admin UI, embedded
         ▲                               │
         │                               ▼
         │                         Operator browser
         │
  ┌──────┴──────────────────────────┐
  │                                 │
  Client runtime (PWA)         Client runtime (PWA)
  Android / Capacitor          Android native
         ▲                           ▲
         └── P2P mesh (ADR-0041) ───┘
```

Component boundaries (post-Phase-3 restructure): `analytics · data · integration · management · metadata · network · security · sync · validation · workflow` at the server; `runtime · apps · sdk · mobile` at the client. Full package layout is in section 4.

**Decision records** -- Load ADR-0001 -> ADR-0042 from `docs/architecture/decisions/`. Entry points worth starting at:
- ADR-0006 -- DHIS2 compatibility engine
- ADR-0007 -- Program-rule execution
- ADR-0015 -- Single-OU device binding
- ADR-0030, ADR-0037, ADR-0041 -- PWA + app-dispatch shell + native Android
- ADR-0032 -- Secret envelope sealing

## 4. Repository map and feature-to-source index

**Top-level layout** (post Phase-2 restructure):

```
agent/               DHIS2 edge agent (central-side probe)
client/
  apps/              {analytics,capture,data-entry,workflow-capture}
  mobile/            {android,capacitor}
  runtime/           PWA runtime (was client/)
  sdk/               Stable app contract (was apps/app-sdk/)
deployment/          {nginx,pilot,postgresql,systemd,tls,packages,scripts}
docs/
  DER_System_Documentation.md   <- this file (authoritative manual)
  architecture/decisions/       ADRs
  evidence/                     Phase-0/1 baseline + migration matrices
  figures/                      diagrams and screenshots (was media/)
  releases/                     current major cycle at top; older under archive/
  requirements/                 FR/NFR registers, traceability
  specifications/nfr/           NFR scenarios (was tests/*)
  ui/                           screen register + per-screen specs
scripts/             repo-wide checkers + dev utilities + evaluation
server/
  admin-ui/          admin UI (was admin-ui/)
  src/main/java/ug/ac/mak/der/
                     analytics · common · data · integration · management
                     · metadata · network · security · sync · validation
                     · workflow
  src/main/resources/db/migration/     Flyway (137 migrations)
tests/               cross-component tests (currently just smoke/)
```

**Feature-to-source index** -- the authoritative lookup, by feature:

| Feature | UI entry | API endpoint | Server owner (post Phase-3) |
|---|---|---|---|
| Aggregate capture | `client/apps/data-entry/` + `server/admin-ui/src/screens/DataAggregate.tsx` | `POST /api/dataValueSets` | `data/aggregate/` + `integration/dhis2/emulator/DataValueSetsController` |
| Aggregate approval | `server/admin-ui/src/screens/DataManagement.tsx` | `/edge-api/v1/approvals` | `data/aggregate/approval/` |
| Event capture | `client/apps/capture/` | `POST /api/events`, `POST /api/tracker` | `data/event/` + `integration/dhis2/emulator/EventsController` |
| Tracker (TEI + enrol + events + relationships) | `client/apps/capture/` | `/api/tracker/*`, `/api/tracker/enrollments`, `/api/tracker/relationships` | `data/tracker/` + `integration/dhis2/emulator/Tracker{Enrollments,Relationships}ApiController` + `TrackerImportCoordinator` |
| Tracker async import | -- | `POST /api/tracker?async=true`, `GET/DELETE /api/tracker/jobs/{id}` | `integration/dhis2/emulator/TrackerJobsController` + `scheduler/TrackerImportWorker` |
| Metadata import + versioning | admin UI metadata screens | `/edge-api/v1/metadata/*` | `metadata/` + `metadata/organisation` + `metadata/category` + `metadata/period` |
| Validation + program rules | -- | `/api/validationRules/*`, `POST /edge-api/v1/workflows/{id}/validate` | `validation/` (engine) + `workflow/ProgramRuleEvaluator` |
| Workflow execution | `server/admin-ui/src/screens/workflow/*` | `/edge-api/v1/workflows/*` | `workflow/` + `workflow/composite/` + `workflow/contribution/` + `workflow/capture/` |
| Operation journal + drain | admin UI monitoring | `/edge-api/v1/journal/*` | `sync/journal/` (publisher, worker, reaper, state) |
| Conflict review | `server/admin-ui/src/screens/sync/AttentionList.tsx` | `/edge-api/v1/journal/conflicts` | `sync/conflict/` |
| Pull reconciliation | admin UI sync | `/edge-api/v1/data/pull`, `/edge-api/v1/sync` | `sync/pull/` + `sync/MetadataSyncController` |
| P2P mesh | client PWA + admin mesh screen | `/edge-api/v1/peer-mesh`, `/edge-api/v1/webrtc` | `network/` + `network/peer/` + `sync/p2p/` |
| DHIS2 compat probe | admin DHIS2 panel | `/edge-api/v1/dhis2`, `/edge-api/v1/compat` | `integration/dhis2/compatibility/` + `integration/dhis2/CompatibilityController` |
| Backup / restore / PITR | admin backup/restore | `/edge-api/v1/backup`, `/edge-api/v1/restore`, `/edge-api/v1/backup/pitr` | `sync/backup/` |
| Analytics engine | admin analytics | `/edge-api/v1/analytics*` | `analytics/` (column + engine + distributed + expression + publication + reconciliation + replay) |
| Security (auth / audit / MFA / break-glass) | admin security | `/edge-api/v1/auth`, `/edge-api/v1/security/*` | `security/auth` + `security/audit` + `security/breakglass` + `security/compliance` + `security/hardening` |
| Device fleet + scheduler + apps | admin devices + apps | `/edge-api/v1/{devices,apps,messaging,provisioning}` | `management/devices` + `management/applications` + `management/scheduler` + `management/messaging` + `management/provisioning` |

Phase-1 migration evidence that produced this index (classification per file, 2 632 tracked files): see `docs/evidence/phase1_*.md`.

## 5. Metadata management and versioning

Metadata is independent of transactional data. Owners: `metadata/` + subpackages `organisation/`, `category/`, `period/`, plus `integration/dhis2/` for remote fetch.

Entry points:
- Snapshot list / diff: `MetadataSnapshotController` -> `metadata/`
- Field candidates (type resolution): `MetadataFieldCandidatesController`
- Drift / diagnostics: `MetadataDiagnosticsController`
- P2P sync of metadata: `sync/p2p/MetadataP2pSyncController`
- UIDs, relationships, option sets: `metadata/RelationshipType*`, `metadata/category/CategoryOptionComboValidator`

Metadata MUST NOT depend on transactional data services. Remote fetch (upstream DHIS2) is owned by `integration/dhis2/`.

## 6. Aggregate, Event and Tracker data management

All three data families are under `data/`:

- `data/aggregate/` -- `AggregateDataValue*`, `OperationJournal{Entry,Repository}`, `CentralDownloadService`, `DatasetCompletionRepository`, plus `approval/` and `completion/` subpackages
- `data/event/` -- `Event`, `EventDivergenceClassifier`, `EventRepository`, `EventService`
- `data/tracker/` -- tracked entities, enrolments, tracker events, relationships, `TrackerService`, `TrackerGraphReconciler`, `TeiUniquenessChecker`, plus `referral/` and `relationship/` subpackages
- `data/draft/` -- unsubmitted drafts (shared between event + tracker)
- `data/attribution/` -- captured-by resolution (links edge users to DHIS2 identities)

Preserved invariants: org-unit scope, period, COC/AOC, program-stage, DHIS2 UID format. The `TrackerImportCoordinator` (under `integration/dhis2/emulator/`) is the single entry point for combined-bundle writes; it routes each row through the appropriate `data/tracker/TrackerService.upsert*` method.

## 7. Validation and program rules

`validation/` owns the shared rule engine (`RuleEngine`, `RuleLexer`, `RuleParser`, `RuleAst`, `RuleExpressionEvaluator`, `D2Functions`) plus `ValidationRuleEvaluator`.

`workflow/ProgramRuleEvaluator` is the workflow-side orchestrator that consumes the engine for program rules.

Supported action set (post Gap #8): ASSIGN, SHOWERROR, SHOWWARNING, WARNONCOMPLETE, ERRORONCOMPLETE, SETMANDATORYFIELD, HIDEFIELD, HIDESECTION, HIDEPROGRAMSTAGE, HIDEOPTION, HIDEOPTIONGROUP, SHOWOPTIONGROUP, SENDMESSAGE, SCHEDULEMESSAGE, WARNONCOMPLETION_ON_FIELD, CREATEEVENT. Unknown actions emit `PROGRAM_RULE_UNSUPPORTED_ACTION` warnings (never silently succeed).

Supported validation functions (post Gap #9): `isNull · isNotNull · firstNonNull · greatest · least · avg · stdDev · median · percentileCont · log · log10 · if`. Deferred for central evaluation only: `I{} · A{} · R{} · OUG{}`.

## 8. Distributed workflow execution and state model

`workflow/` owns the workflow definition, execution state, transitions and dependencies. Subpackages: `capture/`, `composite/`, `contribution/`, plus `CaptureWorkflow*`, `WorkflowRun*`, workflow peer coordination.

See `docs/architecture/decisions/0012-distributed-workflow-execution.md` (and successors) for the state-machine decisions, and `docs/ui/workflow-*` for UI specs.

## 9. Synchronisation, conflict classification and reconciliation

`sync/` owns the operation journal, drain publisher, pull reconciliation, conflict review, drift detection, backup/restore, policy and status.

Subpackages: `journal/` (publisher + worker + reaper + state + stats), `backup/` (backup + restore + PITR + integrity + remote archive + WAL archive), `conflict/`, `drift/`, `p2p/` (metadata-over-P2P), `pull/` (aggregate/event/tracker pullers + cursor).

Conflict classes: `IN_SYNC · CENTRAL_DIVERGED · CENTRAL_DELETED · DUPLICATE_LOCAL`. Drain response is classified by `ResponseClassifier` and the publisher's state machine (`PublishResult`, `TerminalState`).

**Operation journal** is the atomic contract for every mutation -- every write to `data/*` enqueues an `OperationJournalEntry` consumed by `sync/journal/JournalWorker` + `JournalPublisher`.

## 10. DHIS2 integration and compatibility matrix

`integration/dhis2/` has three groups:

- `integration/dhis2/` top level: compat guard, connection config + repository, reference client, pinned version registry, properties
- `integration/dhis2/compatibility/`: capability flags, probe, engine, snapshot + repository, version profiles (V241, V242, V243, V244) + supporting records
- `integration/dhis2/emulator/`: 45+ controllers that serve the `/api/*` emulator surface -- DataValueSets, Events, Tracker, Analytics, Users, System, Dimensions, Schemas, etc. The emulator is explicitly labelled `emulator/` to prevent accidental production use (plan section 5.6).

The compat engine auto-routes per pinned DHIS2 version -- `Dhis2CompatibilityEngine.capabilities()` returns `ImportSummaryShape.CLASSIC` or `TRACKER_IMPORT_REPORT` based on the probed server.

## 11. Network, WAN/LAN and P2P failure scenarios

`network/` owns connectivity, discovery, peer handshake, mesh topology and WebRTC signalling. Subpackage `peer/` handles lifecycle (enrol / revoke / attest) and operations (gossip/announce/forward).

Research scenarios (plan section 13): connected · WAN-unavailable-LAN-intact · edge-server-unavailable-with-P2P · reconnect-and-reconciliation · duplicate-messages · concurrent-edits · interrupted-sync · restart-and-recovery · metadata-mismatch · invalid-references · authorization-failures.

Native + Capacitor Android clients (`client/mobile/`) plus the client PWA run the same P2P stack -- see ADR-0041.

## 12. Security, access control and audit

`security/` subpackages:

- `security/auth/` -- `AuthController`, `MfaController`, `RoleManagementController`
- `security/audit/` -- `SecurityAuditController`, `SecurityAuditEventsController`, audit chain (NFR-21)
- `security/breakglass/` -- admin override path
- `security/compliance/` -- `ComplianceService`, `ComplianceController`
- `security/hardening/` -- hardening configuration
- `security/` root -- `UserAttributionController`, `SecurityHardeningController`, Spring Security configuration

Secret envelope sealing is controlled by `DER_SECURITY_SECRET_KEY` -- unset means `seal()` is pass-through.

Preserved access rules during offline operation and P2P exchange -- `OrgUnitScopeInterceptor` enforces the single-OU binding on every request path.

Never logs credentials, tokens or patient records. See NFR-05 (`docs/specifications/nfr/nfr-05-forbidden-access-matrix.md`) and NFR-14 (offline credential freshness).

## 13. Analytics and reporting

`analytics/` subpackages:

- `analytics/column/` -- 69 files: segment manifest, sink, governor; the on-disk columnar store (runtime output at `analytics-store/` on the server filesystem, gitignored)
- `analytics/engine/` -- 20 files: analytics materialiser, period enumerator, expression context, dimension keys, option-set lookups
- `analytics/distributed/`, `analytics/expression/`, `analytics/publication/`, `analytics/reconciliation/`, `analytics/replay/`, `analytics/benchmark/`, `analytics/dlq/`, `analytics/drilldown/`
- `AnalyticsController`, `AnalyticsEngineController` under `analytics/` -- HTTP adapters

The large `AnalyticsEngineController` (113 KB) is a Phase-6 decomposition target: HTTP mapping stays here, query planning and execution are already in `analytics/engine/` and `analytics/column/`.

## 14. Server administration

`management/` subpackages (every admin UI panel maps here):

- `management/adminui/AdminUiController` -- serves the SPA shell
- `management/devices/` -- device + fleet + hardware
- `management/applications/` -- app catalogue + central app sync (ADR-0037 bundle dispatch)
- `management/scheduler/` -- Quartz jobs (TrackerImportWorker from Gap #4 lives here)
- `management/messaging/` -- device messaging + WebRTC signalling (V2)
- `management/monitoring/` -- admin diagnostics + operator metrics + storage health + system health DTO + clock drift
- `management/ops/` -- operations admin (purge, preflight, storage admission)
- `management/packaging/` -- build artefact packaging
- `management/provisioning/` -- device enrol
- `management/settings/` -- site config + admin settings
- `management/system/` -- system info + BuildInfo (git commit + release)
- `management/activity/` -- recent activity feed
- `management/lifecycle/` -- admin lifecycle (restart/upgrade/retire)
- `management/testing/` -- gated test facility (ops-flag guarded)

## 15. Client runtime, applications, SDK and mobile

See `docs/evidence/phase1_frontend_matrix.md` for the full per-file inventory.

- `client/runtime/` -- PWA; local storage, connectivity, synchronisation, security, metadata, data and workflow coordination; Service Worker + offline queue + install blocker; the device shell that dispatches apps
- `client/apps/{analytics,capture,data-entry,workflow-capture}/` -- each is a signed ESM bundle (ADR-0037) loaded into the runtime shell; Vite + esbuild via `client/runtime/scripts/build-apps.mjs`
- `client/sdk/` -- stable app contract (`@der/app-sdk`): `DerAuth · DerOrgUnit · DerApi · DerOnline · DerDevice` + hooks (`useAuth`, `useOrgUnitBinding`, `useOnlineStatus`, `useDevice`, `useDerApi`)
- `client/mobile/android/` -- native Kotlin + Jetpack Compose client (ADR-0041), Gradle multi-module (`app/` + `core/*` + `feature/*`)
- `client/mobile/capacitor/` -- Capacitor WebView wrap over the PWA for admin/supervisor read-mostly use

Oversized files flagged for internal decomposition (Phase 6 follow-up): `apps/data-entry/src/index.tsx` (7 831 lines), `apps/capture/src/features/event/EventSheetPage.tsx` (2 925 lines), `apps/capture/src/features/tracker/TrackerDetailPage.tsx` (1 944 lines), `apps/capture/src/features/TrackerRelationshipsSection.tsx` (2 040 lines), `client/runtime/src/screens/Help.tsx` (3 760 lines).

## 16. Database design, ERD and migrations

Flyway migrations (post Phase-2): `server/src/main/resources/db/migration/` -- 137 files, `V001__phase02_identity.sql` -> `V137__tracker_async_jobs_persistent_queue.sql`.

**Invariants** (plan section 8):
- Never rename, renumber, edit or reorder applied migrations.
- Schema corrections require a new migration + separate review + backup + upgrade test.
- Flyway history table's CRC32 is content-derived; the Phase-2 move did not change file content.

Highest numbered migrations (SHA-256 recorded in `docs/evidence/phase0_baseline.md` section 5):
- `V133 controlled_sync_defaults`, `V134 operation_provenance_and_idempotency`, `V135 workflow_run_blocking_reason`, `V136 program_rule_created_event` (Gap #7), `V137 tracker_async_jobs_persistent_queue` (Gap #4).

## 17. API contracts and examples

Two public API surfaces:

- **DHIS2-compat `/api/*`** -- served by `integration/dhis2/emulator/*Controller` to let unmodified DHIS2 web apps and Capture apps run against DER. Shape and status codes match pinned DHIS2 versions per the compat engine.
- **DER-native `/edge-api/v1/*`** -- consumed by DER's own admin UI and client runtime. Owned by the distributed controllers across all domain packages.

Verified DHIS2 compat surfaces (post Gaps #1-#9): aggregate `dataValueSets` (create + delete via blank value), events, tracker (single, combined bundle, async jobs, deletion, enrolment retrieval, relationship retrieval). See `docs/evidence/phase1_controllers_matrix.md` for the 89-controller full list.

## 18. Build, installation, configuration and deployment

**Local build**
- `cd server && ./mvnw test` -- server (2 925 tests at HEAD)
- `cd server/admin-ui && npm test -- --run && npm run typecheck`
- `cd client/runtime && npm test -- --run && npm run typecheck`
- `cd agent && mvn test`
- `cd client/mobile/android && ./gradlew build` (Android SDK required)

**Deployment artefacts**
- `.deb`: `deployment/packages/deb/build.sh`
- Portable tarball: `deployment/packages/tarball/build.sh`
- systemd units: `deployment/systemd/`
- Pilot runbook: `deployment/pilot/`

**Configuration** -- `server/src/main/resources/application.yml`; secrets via environment (never commit). `DER_SECURITY_SECRET_KEY` controls envelope sealing. Local dev uses PostgreSQL 17 on `5432` + Tomcat-hosted DHIS2 2.44-SNAPSHOT on `:8080`.

## 19. Developer guide, coding conventions and feature changes

Per plan section 10:
- Add `package-info.java` to meaningful packages (TBD during Phase-7 docs pass)
- JavaDoc on public classes + significant public methods
- TSDoc on exported TypeScript contracts
- Comment the *why*, not the obvious *what*
- Max sizes under review: Java class 500 lines; method 60 lines; React component 400 lines
- Target coverage for core research logic: 85% line, 80% branch

Memory-pinned preferences:
- No AI co-author trailers on commits (socaya is sole author)
- `docs/*` is the authoritative design baseline -- do not regenerate from scratch
- Admin-UI forms are label + input only; no AES / ADR filler copy

Repository checks: `scripts/run_all_checks.sh` (invokes `scripts/check_*.py` + `scripts/evaluation/*`).

## 20. Testing, research methodology and reproducibility

**Test state at Phase-7 consolidation**:
- `server`: 2 925 / 2 925 (server JDK 21, Maven 3.9.9)
- `server/admin-ui`: 1 758 / 1 758 (Node 20.19.6)
- `client/runtime`: 678 / 678
- Total: **5 361 / 5 361**
- Agent (`mvn test`): BUILD SUCCESS, 0 tests

**NFR scenario specs**: `docs/specifications/nfr/` -- compatibility, concurrency, performance, recovery, security, plus five specific NFR files (NFR-05, 07, 14, 30, 31).

**Research scenarios** (plan section 13): spec'd in `docs/specifications/nfr/` and run via `scripts/evaluation/*`. Output under `docs/evaluation/evidence/<phase>/<commit>/`.

**Reproducibility pins**: VERSION file, `pre-restructure-baseline` tag (commit `eb777feb`), Flyway migrations frozen pre-restructure, toolchain versions in `docs/evidence/phase0_baseline.md`.

## 21. Troubleshooting, recovery and manual maintenance

Manual debugging procedure:
1. Reproduce using a synthetic dataset (never live patient data).
2. Identify route + request in browser dev tools.
3. Locate endpoint: `git grep '"/edge-api/v1/<path>"'` -> owning controller -> service -> repository.
4. Inspect sanitised logs with correlation IDs.
5. Query the DER database read-only on a disposable copy.
6. Inspect the operation journal and metadata version.
7. Write a failing regression test under `server/src/test/java/.../<domain>/`.
8. Correct the smallest owning component.
9. Rerun `./mvnw test` + the frontend tests above.
10. Update this manual and the traceability matrix.

Local dev restart: `bash scripts/dev/restart_der_server.sh` -- runs from a copy at `~/.der` so gate rebuilds don't wedge the JVM. Sources `.env.local`.

Recovery and rollback are deployment-level operations. The applied Flyway migration history CANNOT be rewritten; corrections require a new migration.

## 22. Requirements traceability, known limitations and release evidence

- Full traceability: `docs/requirements/traceability-matrix.csv`
- Current + near-past release notes: `docs/releases/der-2.3.*.md`
- Archive of older releases: `docs/releases/archive/` (sharded by major cycle)
- Phase-0 baseline: `docs/evidence/phase0_baseline.md`
- Phase-1 migration matrices (9 files): `docs/evidence/phase1_*.md`

### Current known limitations

- Android and bun not installed on the primary dev machine -- mobile build + any bun-gated script marked NOT RUN in Phase-0 evidence.
- The three oversized Java controllers (`AnalyticsEngineController` 113 KB, `DataModuleController` 100 KB, `CaptureWorkflowController` 58 KB) moved whole-file in Phase 3; internal decomposition is a flagged Phase-6 follow-up.
- The five oversized frontend files (listed in section 15) are also flagged for Phase-6 decomposition.
- Validation deferred surfaces: indicators `I{}`, program indicators `A{}`, org-unit-group `OUG{}`, reporting rate `R{}` -- DHIS2 central evaluation only.
- Capacitor WebView wrap (`client/mobile/capacitor/`) is supported for admin/supervisor read-mostly surfaces only; CHW capture is on the native app.

### Research-protocol disclosure

This manual accompanies a research prototype, not a certified clinical system. No live patient data is used for development or evaluation. AI assistance (Claude) was used during development; see git history and the restructuring plan at `development/restructuring-plan.md` for provenance.
