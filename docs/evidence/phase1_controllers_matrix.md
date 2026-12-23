# DER Phase 1 -- Web Controllers Migration Matrix

Scope: every `*Controller.java` under `server/src/main/java/ug/ac/mak/der/web/` (89 files). Target domain per `development/restructuring-plan.md` section 5.8 ("controllers distributed to owning domains"). Route prefixes extracted mechanically from each file's `@RequestMapping` declaration at commit `6b067015`.

**Conventions**:
- All DER-native routes are under `/edge-api/v1/*` (admin-ui + client call these). None of them move paths in Phase 3 -- only the Java source file moves.
- DHIS2-emulator `/api/*` controllers live in `dhis2emulator/`, not `web/`, and are out of scope for this matrix.
- A controller marked **SPLIT** has a `# lines ~ large` body or mixes concerns per plan section 3; it stays one controller class in Phase 3 (behaviour-preserving move) and only gets decomposed in a separately approved Phase 3 follow-up commit.

Target domain legend:
`META` = `metadata/` · `DATA` = `data/{aggregate,event,tracker}/` · `VAL` = `validation/` · `WF` = `workflow/` · `SYNC` = `sync/` · `INT` = `integration/dhis2/` · `SEC` = `security/` · `NET` = `network/` · `ANAL` = `analytics/` · `MGMT` = `management/*` · `COMMON` = `common/`.

| # | Controller | Route prefix | Target domain | Notes |
|---|---|---|---|---|
| 1 | `ActivityController` | `/edge-api/v1/activity` | **MGMT** | `management/activity` -- pairs with `workflows/ActivityService.java`. |
| 2 | `AdminDiagnosticsController` | `/edge-api/v1/admin/diagnostics` | **MGMT** | `management/monitoring/` |
| 3 | `AdminSettingsController` | `/edge-api/v1/admin/settings` | **MGMT** | `management/settings/` |
| 4 | `AdminUiController` | `/admin`, `/admin/**`, `/favicon.*` | **MGMT** | Static SPA shell handler for admin-ui. Stays near admin-ui bootstrap -- `management/adminui/` or `server/webshell/`. |
| 5 | `AnalyticsController` | `/edge-api/v1/analytics` | **ANAL** | `analytics/` top surface. |
| 6 | `AnalyticsEngineController` | `/edge-api/v1/analytics/v1` | **ANAL** | **SPLIT** (113 KB per plan section 3). Phase 3 move only -- decomposition is a separate follow-up per plan section 5.7. |
| 7 | `AppHubBrowseController` | `/edge-api/v1/admin/apps/hub` | **MGMT** | `management/applications/hub/` |
| 8 | `ApprovalController` | `/edge-api/v1/approvals` | **DATA** | `data/aggregate/approval/` |
| 9 | `AppsController` | `/edge-api/v1/apps` | **MGMT** | `management/applications/` |
| 10 | `AuthController` | `/edge-api/v1/auth` | **SEC** | `security/auth/` |
| 11 | `BackupController` | `/edge-api/v1/backup` | **SYNC** | `sync/backup/` (matches `workflows/backup/` migration). |
| 12 | `BackupPitrController` | `/edge-api/v1/backup/pitr` | **SYNC** | `sync/backup/pitr/` |
| 13 | `BreakGlassController` | `/edge-api/v1/break-glass` | **SEC** | `security/breakglass/` |
| 14 | `CaptureFormController` | `/edge-api/v1/capture` | **WF** | `workflow/capture/` -- pairs with `workflow/CaptureFormService`. |
| 15 | `CaptureWorkflowController` | `/edge-api/v1/workflows` | **WF** | **SPLIT** (58 KB per plan section 3). Phase 3 move only. |
| 16 | `CompatibilityController` | `/edge-api/v1/compat` | **INT** | `integration/dhis2/compat/` |
| 17 | `ComplianceController` | `/edge-api/v1/compliance` | **SEC** | `security/compliance/` |
| 18 | `ConflictReviewController` | `/edge-api/v1/journal/conflicts` | **SYNC** | `sync/conflict/` |
| 19 | `ContributionEventsController` | `/edge-api/v1/workflows/runs/events` | **WF** | `workflow/contribution/` |
| 20 | `DataModuleController` | `/edge-api/v1/data` | **DATA** | **SPLIT** (100 KB per plan section 3). Mixes aggregate/Event/Tracker -- Phase 3 move keeps file whole; decomposition into per-domain controllers is a separate follow-up. |
| 21 | `DataPullController` | `/edge-api/v1/data/pull` | **SYNC** | `sync/pull/` |
| 22 | `DatasetCompletionController` | `/edge-api/v1/aggregate/completion` | **DATA** | `data/aggregate/completion/` |
| 23 | `DeviceController` | `/edge-api/v1/devices` | **MGMT** | `management/devices/` |
| 24 | `DeviceMessageController` | `/edge-api/v1/messaging` | **MGMT** | `management/messaging/` (pending INVESTIGATE row in server-packages matrix row 16). |
| 25 | `Dhis2CompatibilityController` | `/edge-api/v1/dhis2` | **INT** | `integration/dhis2/compat/` |
| 26 | `Dhis2ConnectionController` | `/edge-api/v1/admin/dhis2-connection` | **INT** | `integration/dhis2/connection/` |
| 27 | `DomainCompositeController` | `/edge-api/v1/domain/composites` | **WF** | `workflow/composite/` |
| 28 | `DomainCompositeKindController` | `/edge-api/v1/domain/composite-kinds` | **WF** | `workflow/composite/` |
| 29 | `DraftController` | `/edge-api/v1/drafts` | **DATA** | `data/draft/` (shared between Event/Tracker -- verify scope). |
| 30 | `DriftController` | `/edge-api/v1/sync/drift` | **SYNC** | `sync/drift/` |
| 31 | `EdgeSystemInfoController` | `/edge-api/v1/system` | **MGMT** | `management/system/` |
| 32 | `EnrollmentController` | `/edge-api/v1/tracker/enrollments` | **DATA** | `data/tracker/enrolment/` |
| 33 | `EnrolmentNoteController` | `/edge-api/v1/tracker/enrolments/{enrollmentUid}/notes` | **DATA** | `data/tracker/enrolment/` |
| 34 | `EventDivergenceController` | `/edge-api/v1/events/divergence` | **DATA** | `data/event/` |
| 35 | `FleetController` | `/edge-api/v1` | **MGMT** | `management/devices/fleet/` -- the bare `/edge-api/v1` mapping on the class is unusual; audit the method-level paths before the move. |
| 36 | `HardwareController` | `/edge-api/v1/system/hardware` | **MGMT** | `management/devices/hardware/` |
| 37 | `JournalOperationLookupController` | `/edge-api/v1/journal/operations` | **SYNC** | `sync/journal/` |
| 38 | `JournalReferralController` | `/edge-api/v1/journal` | **SYNC** | `sync/journal/referral/` |
| 39 | `JournalStateController` | `/edge-api/v1/journal/state` | **SYNC** | `sync/journal/` |
| 40 | `JournalStatsController` | `/edge-api/v1/journal/stats` | **SYNC** | `sync/journal/` |
| 41 | `JournalWorkerController` | `/edge-api/v1/journal/worker` | **SYNC** | `sync/journal/` |
| 42 | `LifecycleController` | `/edge-api/v1/admin/lifecycle` | **MGMT** | `management/lifecycle/` |
| 43 | `MetadataDiagnosticsController` | `/edge-api/v1/metadata` | **META** | `metadata/diagnostics/` |
| 44 | `MetadataFieldCandidatesController` | `/edge-api/v1/metadata/field-candidates` | **META** | `metadata/` |
| 45 | `MetadataP2pSyncController` | `/edge-api/v1/metadata/p2p` | **SYNC** | **AMBIG** -- metadata-over-P2P. Belongs in `sync/p2p/metadata/` *or* `metadata/sync/` depending on who owns the transport. Decide after jdeps measurement. |
| 46 | `MetadataSnapshotController` | `/edge-api/v1/metadata/snapshots` | **META** | `metadata/snapshot/` |
| 47 | `MetadataSyncController` | `/edge-api/v1/sync` | **SYNC** | `sync/metadata/` -- route sits under `/sync` so transport-first. |
| 48 | `MfaController` | `/edge-api/v1/auth/mfa` | **SEC** | `security/auth/mfa/` |
| 49 | `NetworkController` | `/edge-api/v1/network` | **NET** | `network/` |
| 50 | `NetworkTopologyController` | `/edge-api/v1/network/mesh` | **NET** | `network/mesh/` |
| 51 | `OperationsAdminController` | `/edge-api/v1/admin/ops` | **MGMT** | `management/ops/` |
| 52 | `OperatorMetricsController` | `/edge-api/v1/admin/metrics` | **MGMT** | `management/monitoring/` |
| 53 | `OrgUnitBindingController` | `/edge-api/v1/system/org-unit` | **META** | `metadata/organisation/binding/` |
| 54 | `PackagingController` | `/edge-api/v1/packaging` | **MGMT** | `management/packaging/` |
| 55 | `PeerLifecycleController` | `/edge-api/v1/peer-lifecycle` | **NET** | `network/peer/lifecycle/` |
| 56 | `PeerMeshController` | `/edge-api/v1/peer-mesh` | **NET** | `network/mesh/` |
| 57 | `PeerOperationsController` | `/edge-api/v1/peer/operations` + `/edge-api/v1/auth/peer-attestation` | **NET** + **SEC** | Mixes peer ops (NET) with peer-attestation auth (SEC). Move to `network/peer/` and either split the attestation endpoint out or accept the single cross-cutting controller with a note. |
| 58 | `ProvisioningController` | `/edge-api/v1/provisioning` | **MGMT** | `management/provisioning/` |
| 59 | `ReferralAckController` | `/edge-api/v1/referrals` | **DATA** | `data/tracker/referral/` (pairs with `workflows/referral/`). |
| 60 | `ReferralInboxController` | `/edge-api/v1/referral/inbox` | **DATA** | `data/tracker/referral/` |
| 61 | `RelationshipAdminActionsController` | `/edge-api/v1/admin/relationships` | **DATA** | `data/tracker/relationship/admin/` |
| 62 | `RelationshipDiagnosticsController` | `/edge-api/v1/admin/relationships/diagnostics` | **DATA** | `data/tracker/relationship/admin/` |
| 63 | `RelationshipTypeAliasController` | `/edge-api/v1/admin/relationship-types` | **META** | `metadata/relationship-type/` |
| 64 | `RelationshipTypeController` | `/edge-api/v1/relationship-types` | **META** | `metadata/relationship-type/` |
| 65 | `RestoreController` | `/edge-api/v1/restore` | **SYNC** | `sync/backup/restore/` |
| 66 | `RoleManagementController` | `/edge-api/v1/admin/roles` | **SEC** | `security/role/` |
| 67 | `SecurityAuditController` | `/edge-api/v1/security/audit` | **SEC** | `security/audit/` |
| 68 | `SecurityAuditEventsController` | `/edge-api/v1/security/audit/events` | **SEC** | `security/audit/` |
| 69 | `SecurityHardeningController` | `/edge-api/v1/security/hardening` | **SEC** | `security/hardening/` |
| 70 | `SiteConfigController` | `/edge-api/v1/site/config` | **MGMT** | `management/settings/site/` |
| 71 | `StorageHealthController` | `/edge-api/v1/system` | **MGMT** | `management/monitoring/storage/` |
| 72 | `SyncJobsController` | `/edge-api/v1/sync/jobs` | **SYNC** | `sync/jobs/` |
| 73 | `SyncNotifyController` | `/edge-api/v1/sync/notify` | **SYNC** | `sync/notify/` |
| 74 | `SyncPolicyController` | `/edge-api/v1/sync/policy` | **SYNC** | `sync/policy/` |
| 75 | `SyncStatusController` | `/edge-api/v1/records` | **SYNC** | `sync/status/` -- the `/records` prefix is historical; verify no client depends on it before moving source. |
| 76 | `SystemController` | `/edge-api/v1/system` | **MGMT** | `management/system/` |
| 77 | `TestingController` | `/edge-api/v1/testing` | **MGMT** | `management/testing/` -- gated test facility (CLAUDE.md memory indicates test-only); confirm `@Profile` guards before move. |
| 78 | `TrackedEntityController` | `/edge-api/v1/tracked-entities` | **DATA** | `data/tracker/entity/` |
| 79 | `TrackedEntityUidMigrationController` | `/edge-api/v1/admin/tei` | **DATA** | `data/tracker/entity/admin/` |
| 80 | `TrackerEventController` | `/edge-api/v1/tracker/events` | **DATA** | `data/tracker/event/` |
| 81 | `TrackerRelationshipController` | `/edge-api/v1/tracker/relationships` | **DATA** | `data/tracker/relationship/` |
| 82 | `UserAttributionController` | `/edge-api/v1/admin/users` | **SEC** | `security/user/` |
| 83 | `WebRtcController` | `/edge-api/v1/webrtc` | **NET** | `network/webrtc/` |
| 84 | `WorkflowActivityController` | `/edge-api/v1/workflows/activity` | **WF** | `workflow/activity/` |
| 85 | `WorkflowMetricsController` | `/edge-api/v1/workflows/metrics` | **WF** | `workflow/metrics/` -- considered placing under MGMT monitoring, but metrics are workflow-scoped so keep co-located. |
| 86 | `WorkflowPeerController` | `/edge-api/v1/workflows/peers` | **WF** | `workflow/peer/` |
| 87 | `WorkflowPrefetchController` | `/edge-api/v1/workflows/prefetch` | **WF** | `workflow/prefetch/` |
| 88 | `WorkflowRunController` | `/edge-api/v1/workflows` | **WF** | `workflow/run/` -- same base path as `CaptureWorkflowController` (#15). Verify no @RequestMapping conflict (one may be method-level only). |
| 89 | `WorkflowStepOwnershipController` | `/edge-api/v1/workflows/steps` | **WF** | `workflow/step/` |

## Target-domain rollup

| Target | Count | Representative controllers |
|---|---:|---|
| `management/*` | 20 | AdminUi, AdminDiagnostics, AdminSettings, AppHubBrowse, Apps, Device, DeviceMessage, EdgeSystemInfo, Fleet, Hardware, Lifecycle, OperationsAdmin, OperatorMetrics, Packaging, Provisioning, SiteConfig, StorageHealth, System, Testing, Activity |
| `data/*` (incl. tracker/aggregate/event/referral/relationship) | 14 | Approval, DataModule, DatasetCompletion, Draft, Enrollment, EnrolmentNote, EventDivergence, ReferralAck, ReferralInbox, RelationshipAdminActions, RelationshipDiagnostics, TrackedEntity, TrackedEntityUidMigration, TrackerEvent, TrackerRelationship |
| `sync/*` | 15 | Backup, BackupPitr, ConflictReview, DataPull, Drift, JournalOperationLookup, JournalReferral, JournalState, JournalStats, JournalWorker, MetadataSync, Restore, SyncJobs, SyncNotify, SyncPolicy, SyncStatus |
| `workflow/*` | 10 | CaptureForm, CaptureWorkflow, ContributionEvents, DomainComposite, DomainCompositeKind, WorkflowActivity, WorkflowMetrics, WorkflowPeer, WorkflowPrefetch, WorkflowRun, WorkflowStepOwnership |
| `security/*` | 9 | Auth, BreakGlass, Compliance, Mfa, RoleManagement, SecurityAudit, SecurityAuditEvents, SecurityHardening, UserAttribution |
| `metadata/*` | 6 | MetadataDiagnostics, MetadataFieldCandidates, MetadataSnapshot, OrgUnitBinding, RelationshipType, RelationshipTypeAlias |
| `integration/dhis2/*` | 3 | Compatibility, Dhis2Compatibility, Dhis2Connection |
| `analytics/*` | 2 | Analytics, AnalyticsEngine |
| `network/*` | 7 (incl. one cross-cutting) | Network, NetworkTopology, PeerLifecycle, PeerMesh, PeerOperations (cross-cutting), WebRtc, plus MetadataP2pSync (ambiguous) |
| **Total** | **89** | matches `ls *Controller.java` count above |

## Ambiguous / cross-cutting controllers (resolve during Phase 2 jdeps measurement)

| Controller | Issue | Candidate resolution |
|---|---|---|
| `MetadataP2pSyncController` | Metadata-over-P2P -- straddles META and SYNC | Move with transport (`sync/p2p/metadata/`); metadata domain exposes a thin read port. |
| `PeerOperationsController` | Mixes `/peer/operations` (NET) with `/auth/peer-attestation` (SEC) | Phase 3 move keeps both endpoints together under `network/peer/`; Phase 3 follow-up can split attestation. |
| `WorkflowRunController` vs `CaptureWorkflowController` | Same `/edge-api/v1/workflows` class-level mapping on two files | Verify route conflict is only at method level; otherwise consolidate. |
| `SyncStatusController` route `/edge-api/v1/records` | Route name doesn't match class name | Verify the historical `/records` prefix -- move only if no client pin exists; otherwise document the mismatch and preserve. |
| `FleetController` route `/edge-api/v1` | Class-level mapping is the bare base | Read method-level mappings before the move; the class may provide top-level diagnostic endpoints. |

## Oversized controllers to decompose in a **separate, approved** Phase 3 follow-up

Per plan section 3 and the server-packages matrix row 1/2:

| Controller | Size | Decomposition plan |
|---|---|---|
| `AnalyticsEngineController` | 113 KB | Split per analytics sub-feature (column/segment/manifest/sink/governor/engine), push logic into `analytics/engine/*` services. |
| `DataModuleController` | 100 KB | Split per data domain (aggregate / event / tracker). |
| `CaptureWorkflowController` | 58 KB | Separate capture API and workflow orchestration (plan section 5.4). |

Phase 3's first commit for each of these is a **behaviour-preserving move** of the whole file into the target package. Decomposition is a *separate* follow-up commit, so the diff stays reviewable.

## Approval items for this artefact

- [ ] The 89 target-domain assignments are accepted as the Phase 3 destination map.
- [ ] The five ambiguous rows are resolved by Phase 2 jdeps measurement before the move.
- [ ] Oversized controllers (AnalyticsEngine, DataModule, CaptureWorkflow) migrate in two commits: wholesale move, then decomposition.
- [ ] All DER-native URLs under `/edge-api/v1/*` are **preserved** across the move (no route changes in Phase 3).
