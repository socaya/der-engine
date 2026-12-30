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
- Full architecture decision log -- `docs/architecture/decisions/` (44 ADRs: ADR-0001 -> ADR-0044)

## 2. Functional and non-functional requirements, stable IDs

FR and NFR registers are authoritative under `docs/requirements/`:

- `docs/requirements/functional-requirements.md` -- FR-01 -> FR-18
- `docs/requirements/non-functional-requirements.md` -- NFR-01 -> NFR-35
- `docs/verification/traceability-matrix.csv` -- per-requirement status + source anchors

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

**Decision records** -- Load ADR-0001 -> ADR-0044 from `docs/architecture/decisions/`. Entry points worth starting at:
- ADR-0006 -- DHIS2 compatibility engine
- ADR-0007 -- Program-rule execution
- ADR-0015 -- Single-OU device binding
- ADR-0030, ADR-0037, ADR-0041 -- PWA + app-dispatch shell + native Android
- ADR-0032 -- Secret envelope sealing
- ADR-0043 -- Policy-driven workflows and multi-protocol domain handovers (`V145`/`V146`)
- ADR-0044 -- Real-time on-edge analytics and central DataStore mirroring (`V144`)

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
  src/main/resources/db/migration/     Flyway (146 migrations: V001 -> V146)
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
| Workflow policies & handovers | `server/admin-ui/src/screens/workflow/*` + `client/runtime/src/screens/HandoverQueue.tsx` + `client/runtime/src/handovers/` + Android `feature/workflow/` & `DerHandoverSection` | `/edge-api/v1/workflows/*`, `/edge-api/v1/handovers/*` (`?domain=AGGREGATE\|EVENT\|TRACKER`) | `workflow/` (`WorkflowPolicyRepository`, `SessionDeviceBindingFilter`, `ImplicitWorkflowAdvancer`, `WorkflowHandoverController`, `DeviceOwnerEnforcementInterceptor`) |
| Operation journal + drain | admin UI monitoring | `/edge-api/v1/journal/*` | `sync/journal/` (publisher, worker, reaper, state) |
| Conflict review | `server/admin-ui/src/screens/sync/AttentionList.tsx` | `/edge-api/v1/journal/conflicts` | `sync/conflict/` |
| Pull reconciliation | admin UI sync | `/edge-api/v1/data/pull`, `/edge-api/v1/sync` | `sync/pull/` + `sync/MetadataSyncController` |
| P2P mesh & handovers | client PWA `/peers`, `/handovers` + Android `core/p2p` & `HandoverRepository` | `/edge-api/v1/peer-mesh`, `/edge-api/v1/webrtc`, `/edge-api/v1/handovers/p2p-receive` | `network/` + `network/peer/` + `sync/p2p/` + `workflow/WorkflowHandoverController` |
| DHIS2 compat & core apps | admin DHIS2 panel + client `/dhis2/status` + App Launcher (`DHIS2 Apps`) | `/edge-api/v1/dhis2`, `/edge-api/v1/compat`, `/api/dataStore/**` | `integration/dhis2/compatibility/` + `integration/dhis2/emulator/` + `CentralDataStoreSyncService` |
| Backup / restore / PITR | admin backup/restore | `/edge-api/v1/backup`, `/edge-api/v1/restore`, `/edge-api/v1/backup/pitr` | `sync/backup/` |
| Real-time analytics & PIs | admin analytics + DHIS2 Data Visualizer / Dashboard / Maps / Line Listing | `/edge-api/v1/analytics*`, `/api/analytics*`, `/api/analytics/events*` | `analytics/` (`AnalyticsLiveIngester`, `AnalyticsWriteEpoch`, `CompiledProgramIndicatorCache`, `column/`, `engine/`, `expression/`) + `integration/dhis2/emulator/LocalAnalyticsEvaluator` |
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

## 8. Distributed workflow policies and multi-protocol handovers

`workflow/` owns policy-driven workflow governance, implicit advancement, and domain-scoped handovers (ADR-0043, `V145`–`V146`):

- **Policy Engine (`V145`)**: Workflows bind to DHIS2 metadata (`DATA_SET`, `PROGRAM`, `PROGRAM_STAGE`) and configure `enforcement_mode` (`STRICT | ADVISORY | OPEN`), `sync_policy` (`IMMEDIATE | REQUIRE_APPROVAL | ON_RUN_COMPLETE`), `target_app_key`, and `scope_reads`.
- **Transparent Device Binding & Implicit Advancement**: `SessionDeviceBindingFilter` resolves the enrolled device from the authenticated session so unmodified DHIS2 apps require no custom headers. `DeviceOwnerEnforcementInterceptor` enforces ownership policies; `ImplicitWorkflowAdvancer` hooks committed writes on `/api/dataValueSets`, `/api/dataValues`, `/api/events`, and `/api/tracker` to advance runs, hold journal entries when supervisor approval is required, and create next-step handovers.
- **Data-Domain Handovers (`V146`)**: Every handover in `der.workflow_handover` is classified as `AGGREGATE`, `EVENT`, or `TRACKER`. `/edge-api/v1/handovers/{incoming,tracking}` support `?domain=` filtering and return `countsByDomain`; `/edge-api/v1/handovers/{manual,p2p-receive}` and `/runs/{runId}/{approve,reject}` coordinate LAN, P2P, and supervisor review.
- **Multi-Protocol Client Delivery**: Web (`handoverService.ts`, `DomainHandoverBar.tsx`, `/handovers`) and Android (`HandoverRepository.kt`, `DerHandoverSection.kt`, `WorkflowScreen.kt`) merge LAN HTTP/SSE, WebRTC DPP/1 (`workflow:run-advance` carrying `dataDomain`), and local offline vaults with automatic `/p2p-receive` reconciliation on reconnect — surfaced inline by data domain without slide-over drawers.

See ADR-0018, ADR-0022–0026, ADR-0038, and ADR-0043 under `docs/architecture/decisions/`.

## 9. Synchronisation, conflict classification and reconciliation

`sync/` owns the operation journal, drain publisher, pull reconciliation, conflict review, drift detection, backup/restore, policy and status.

Subpackages: `journal/` (publisher + worker + reaper + state + stats), `backup/` (backup + restore + PITR + integrity + remote archive + WAL archive), `conflict/`, `drift/`, `p2p/` (metadata-over-P2P), `pull/` (aggregate/event/tracker pullers + cursor).

Conflict classes: `IN_SYNC · CENTRAL_DIVERGED · CENTRAL_DELETED · DUPLICATE_LOCAL`. Drain response is classified by `ResponseClassifier` and the publisher's state machine (`PublishResult`, `TerminalState`).

**Operation journal** is the atomic contract for every mutation -- every write to `data/*` enqueues an `OperationJournalEntry` consumed by `sync/journal/JournalWorker` + `JournalPublisher`.

## 10. DHIS2 integration and compatibility matrix

`integration/dhis2/` has three groups:

- `integration/dhis2/` top level: compat guard, connection config + repository, reference client, pinned version registry, properties
- `integration/dhis2/compatibility/`: capability flags, probe, engine, snapshot + repository, version profiles (V241, V242, V243, V244) + supporting records
- `integration/dhis2/emulator/`: 45+ controllers that serve the `/api/*` emulator surface across all 24 official DHIS2 core apps (Aggregate Data Entry, Capture, Dashboard, Data Visualizer, Maps, Line Listing, Data Quality, Reports, Maintenance, Datastore, Users, Settings, Scheduler, Messaging, Interpretations, etc. — see `docs/compat/dhis2-core-apps-review.md`).
- **Central DataStore Mirror & Custom Apps (ADR-0044)**: `CentralDataStoreSyncService` mirrors Central DHIS2 `/api/dataStore/{ns}/{key}` into `der.app_data_store` at startup, after metadata sync, and read-through on cache miss (with a 60-second negative cache), enabling unmodified custom DHIS2 apps (`mu-hiv-tracker`, `eregisters`) to run offline and on-LAN. `AppStaticHandler` provides deterministic SVG icon fallbacks when an app bundle omits `icon.png`.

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

## 13. Real-time analytics and reporting

`analytics/` and `integration/dhis2/emulator/` combine an on-edge real-time analytics pipeline (`V144`, ADR-0044) with a native columnar store:

- `analytics/engine/` -- async coalescing micro-batch `AnalyticsLiveIngester` (filter-flip + tombstone retraction + single-event support), `AnalyticsWriteEpoch` (atomic write invalidation counter), `CompiledProgramIndicatorCache`, `EventExpressionContext`, `EnrollmentExpressionContext`, `ProgramIndicatorSyncService` (`source_uid` + `analyticsPeriodBoundaries`), `AnalyticsMaterializer`, `AnalyticsDefinitionService`.
- `analytics/expression/` -- `Evaluator` supporting 20 DHIS2 `d2:*` functions (`daysBetween`, `yearsBetween`, `weeksBetween`, `monthsBetween`, `minutesBetween`, `hasValue`, `condition`, `oizp`, `zing`, `zpvc`, `round`, `ceil`, `floor`, `modulus`, `concatenate`, `left`, `right`, `length`, `substring`, `validatePattern`).
- `integration/dhis2/emulator/` -- `LocalAnalyticsEvaluator` (live on-the-fly `EVENT` & `ENROLLMENT` Program Indicators including distinct `V{tei_count}` and SQL date bounds), `AnalyticsQueryController` and `EventAnalyticsController` with `QueryGovernor` concurrency caps, write-epoch-keyed LRU response caching, and monthly -> quarterly/yearly period roll-ups.
- `analytics/column/` -- native on-disk columnar segment store, codecs, manifest store, vectorised executor, and `QueryGovernor` (`analytics-store/` runtime output, gitignored).
- `analytics/distributed/`, `analytics/publication/`, `analytics/reconciliation/`, `analytics/replay/`, `analytics/benchmark/`, `analytics/dlq/`, `analytics/drilldown/`.
- `AnalyticsController`, `AnalyticsEngineController` -- DER-native analytics HTTP adapters.

See `docs/analytics/ARCHITECTURE.md` and `docs/analytics/IMPLEMENTATION_INVENTORY.md`.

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

- `client/runtime/` -- PWA; local storage, connectivity, synchronisation, security, metadata, data, and multi-protocol handover coordination (`src/handovers/handoverService.ts`, `DomainHandoverBar.tsx`, `src/screens/HandoverQueue.tsx`). The App Launcher (`DerAppLauncher.tsx`) separates **DER Modules**, **DER Apps**, and **DHIS2 Apps**, keying catalogue entries by `(hostKind, appKey)` so DHIS2 Capture (`?host=dhis2`) and DER Capture coexist. All screens follow the institutional flat DER design system (`0px` border-radius, hairline borders, no AI pastel fills/chips, non-overlay inline domain queues on Home, Aggregate Data Entry, Programs, and embedded capture apps).
- `client/apps/{analytics,capture,data-entry,workflow-capture}/` -- signed ESM bundles (ADR-0037) loaded into the runtime shell; Vite + esbuild via `client/runtime/scripts/build-apps.mjs`
- `client/sdk/` -- stable app contract (`@der/app-sdk`): `DerAuth · DerOrgUnit · DerApi · DerOnline · DerDevice` + hooks (`useAuth`, `useOrgUnitBinding`, `useOnlineStatus`, `useDevice`, `useDerApi`)
- `client/mobile/android/` -- native Kotlin + Jetpack Compose client (ADR-0041, ADR-0043), Gradle multi-module (`app/` + `core/*` + `feature/*`), featuring zero-radius `DerHandoverSection`, multi-protocol `HandoverRepository` (LAN + WebRTC DPP/1 P2P + persistent offline vault), and domain-scoped inline queues on Home, Data Entry (`AGGREGATE`), Capture (`EVENT | TRACKER`), and the dedicated Handovers tab.
- `client/mobile/capacitor/` -- Capacitor WebView wrap over the PWA for admin/supervisor read-mostly use

Oversized files flagged for internal decomposition (Phase 6 follow-up): `apps/data-entry/src/index.tsx` (7 831 lines), `apps/capture/src/features/event/EventSheetPage.tsx` (2 925 lines), `apps/capture/src/features/tracker/TrackerDetailPage.tsx` (1 944 lines), `apps/capture/src/features/TrackerRelationshipsSection.tsx` (2 040 lines), `client/runtime/src/screens/Help.tsx` (3 760 lines).

## 16. Database design, ERD and migrations

Flyway migrations: `server/src/main/resources/db/migration/` -- 146 files, `V001__phase02_identity.sql` -> `V146__workflow_handover_domain.sql`.

**Invariants** (plan section 8):
- Never rename, renumber, edit or reorder applied migrations.
- Schema corrections require a new migration + separate review + backup + upgrade test.
- Flyway history table's CRC32 is content-derived; the Phase-2 move did not change file content.

Recent migrations (`V133` -> `V146`):
- `V133__controlled_sync_defaults.sql`, `V134__operation_provenance_and_idempotency.sql`, `V135__workflow_run_blocking_reason.sql`, `V136__program_rule_created_event.sql`, `V137__tracker_async_jobs_persistent_queue.sql`
- `V138__p2p_revocation_and_inbox_stale.sql`, `V139__merge_policy_scaffolding.sql`, `V140__merge_lww_dispatch.sql`, `V141__merge_commutative_dispatch.sql`
- `V142__edge_device_unlock_reset.sql`, `V143__role_authority_devices_unlock_reset.sql`
- `V144__analytics_realtime_indexes.sql` -- composite indexes for real-time local aggregate, event, enrolment, and Program Indicator analytics (ADR-0044)
- `V145__workflow_policy_engine.sql` -- workflow `enforcement_mode`, `sync_policy`, `target_app_key`, `scope_reads`, and `der.workflow_handover` table (ADR-0043)
- `V146__workflow_handover_domain.sql` -- `data_domain` (`AGGREGATE | EVENT | TRACKER`) classification + index on `der.workflow_handover` (ADR-0043)

## 17. API contracts and examples

Two public API surfaces:

- **DHIS2-compat `/api/*`** -- served by `integration/dhis2/emulator/*Controller` to let unmodified DHIS2 web apps and Capture apps run against DER. Shape and status codes match pinned DHIS2 versions per the compat engine.
- **DER-native `/edge-api/v1/*`** -- consumed by DER's own admin UI and client runtime. Owned by the distributed controllers across all domain packages.

Verified DHIS2 compat surfaces: full support across all 24 official DHIS2 core apps (`docs/compat/dhis2-core-apps-review.md`) including aggregate `dataValueSets` / `dataValues` / `completeDataSetRegistrations`, events, tracker (single, combined bundle, async jobs, deletion, enrolments, relationships), real-time `/api/analytics` & `/api/analytics/events`, `/api/geoFeatures`, `/api/dashboards` / `/api/visualizations` / `/api/eventVisualizations`, and mirrored `/api/dataStore/**`. DER-native `/edge-api/v1/handovers/{incoming,tracking,approvals,manual,p2p-receive,{id}/open,runs/{id}/approve|reject}` powers cross-device handovers. See `docs/evidence/phase1_controllers_matrix.md` for the controller index.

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

**Test state (as of `2026-12-30`, commit `de83ac86`)**:
- `server`: full Checkstyle (`0` violations) + `1 243/1 243` analytics & emulator tests + `464/464` workflow & emulator tests passing on JDK 21 / Maven 3.9.9 (building on the `2 925` full-suite baseline)
- `server/admin-ui`: `1 767 / 1 767` passing + Vite production build green
- `client/runtime`: `728 / 728` passing (`70` test files) + `tsc -b && vite build` green
- `client/mobile/android`: all 9 Gradle modules (`:core:p2p`, `:core:domain`, `:core:data`, `:core:design`, `:core:sync`, `:feature:dataentry`, `:feature:capture`, `:feature:workflow`, `:app`) compile cleanly + `:core:sync:testDebugUnitTest` green
- `agent` (`mvn test`): BUILD SUCCESS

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

- Full traceability: `docs/verification/traceability-matrix.csv`
- Current + near-past release notes: `docs/releases/der-2.3.*.md`
- Archive of older releases: `docs/releases/archive/` (sharded by major cycle)
- Phase-0 baseline: `docs/evidence/phase0_baseline.md`
- Phase-1 migration matrices (9 files): `docs/evidence/phase1_*.md`

### Current known limitations

- Custom DHIS2 apps that hardcode metadata UIDs absent from the paired Central DHIS2 instance cannot resolve those UIDs locally; all metadata and `dataStore` namespaces present on Central DHIS2 are mirrored automatically (`CentralDataStoreSyncService`).
- The three oversized Java controllers (`AnalyticsEngineController`, `DataModuleController`, `CaptureWorkflowController`) and five oversized frontend files (section 15) remain flagged for internal decomposition.
- Validation rule expressions referencing `I{}`, `A{}`, `OUG{}`, and `R{}` remain deferred to Central DHIS2 (note: Program Indicator analytics evaluation itself is fully implemented locally via `LocalAnalyticsEvaluator`).
- Capacitor WebView wrap (`client/mobile/capacitor/`) is supported for admin/supervisor read-mostly surfaces only; CHW capture and multi-protocol handovers run natively on `client/mobile/android/`.

### Research-protocol disclosure

This manual accompanies a research prototype, not a certified clinical system. No live patient data is used for development or evaluation. AI assistance (Claude) was used during development; see git history and the restructuring plan at `development/restructuring-plan.md` for provenance.
