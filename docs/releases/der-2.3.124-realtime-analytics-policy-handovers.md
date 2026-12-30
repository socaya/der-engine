# der-2.3.124-realtime-analytics-policy-handovers

**Date:** 2026-12-30
**Commit:** `de83ac86` (on `main`)
**Previous milestone:** `der-2.3.124-p2p-dpp-dbe`
**Migrations applied:** `V144__analytics_realtime_indexes.sql`, `V145__workflow_policy_engine.sql`, `V146__workflow_handover_domain.sql`
**Verification:** Server `464/464` workflow + emulator tests (and `1 243/1 243` analytics + emulator tests; `0` Checkstyle violations) · Admin-UI `1 767/1 767` + Vite build · Web Client `728/728` + `tsc -b && vite build` · Android all 9 Gradle modules compiled + `:core:sync:testDebugUnitTest` passed · Live DER Server verified `UP` on `V146`.

---

## Headline

Four major capabilities shipped end-to-end across DER Server, Admin-UI, Web Client, and Native Android:

1. **Real-Time On-Edge Analytics & Full Program Indicators (`V144`, ADR-0044)** — local aggregate, event, enrolment, and Program Indicator analytics update live as captures commit, governed by `QueryGovernor` and `AnalyticsWriteEpoch` LRU caching with zero dependency on Central DHIS2 analytics tables.
2. **24 Official DHIS2 Core Apps + Central DataStore Mirror** — complete DHIS2 emulator parity for Dashboard, Data Visualizer, Capture, Aggregate Data Entry, Maps, Line Listing, Data Quality, Reports, and admin apps, plus automatic Central `dataStore` mirroring (`CentralDataStoreSyncService`) for custom apps (`mu-hiv-tracker`, `eregisters`).
3. **Policy-Driven Workflows & Multi-Protocol Domain Handovers (`V145`/`V146`, ADR-0043)** — workflows enforce device ownership and supervisor approval gates invisibly on native DHIS2 writes, classify handovers by data domain (`AGGREGATE | EVENT | TRACKER`), and surface them via non-overlay inline queues and a dedicated `/handovers` workspace over LAN HTTP/SSE, WebRTC DPP/1 P2P Mesh, and Offline Vault across Web and Android.
4. **Institutional Flat DER Design System** — zero border-radius (`0px`), removal of AI pastel fills/chips, compact tables and headers, redesigned Admin Overview KPI dashboard, fullscreen utility pages, and separated App Launcher (`DER Modules`, `DER Apps`, `DHIS2 Apps`).

---

## Key Changes by Component

### Server (`server/`)
- **Migrations**: `V144__analytics_realtime_indexes.sql`, `V145__workflow_policy_engine.sql`, `V146__workflow_handover_domain.sql`.
- **Real-time Analytics**: `AnalyticsWriteEpoch`, `CompiledProgramIndicatorCache`, async coalescing `AnalyticsLiveIngester` (filter-flip + tombstone retraction + single-event support), 20-function DHIS2 `d2:*` `Evaluator`, `EventExpressionContext`, `EnrollmentExpressionContext`, `ProgramIndicatorSyncService`, `LocalAnalyticsEvaluator`, and write-epoch LRU caching + period roll-ups in `AnalyticsQueryController` and `EventAnalyticsController`.
- **Central DataStore & App Assets**: `CentralDataStoreSyncService` (startup + post-metadata-sync + read-through pull-on-miss with 60 s negative cache; verified live mirroring 16 namespaces / 44 keys), SVG fallback icons in `AppStaticHandler` / `AppsController`.
- **Policy Workflows & Domain Handovers**: `WorkflowPolicyRepository`, `SessionDeviceBindingFilter`, `ImplicitWorkflowAdvancer`, `WorkflowHandoverController` (`?domain=`, `countsByDomain`, `/manual`, `/p2p-receive`, `/open`, `/runs/{id}/approve|reject`), updated `DeviceOwnerEnforcementInterceptor`, `CaptureWorkflowContributionIngest`, `WorkflowQueueStream`.
- **Tests**: `RealtimeAnalyticsAndPiTest`, `CentralDataStoreSyncServiceTest`, `WorkflowPolicyAndHandoverTest`.

### Admin-UI (`server/admin-ui/`)
- Redesigned Overview KPI Dashboard with DER-relevant operational KPIs.
- Cleaned Workflows list and 4-step workflow wizard (`WorkflowForm.tsx`, `wizardMetadata.ts`, `edgeApi.ts`) aligned with `enforcementMode`, `syncPolicy`, `targetAppKey`, and `scopeReads`.
- Removed decorative border-radius, pastel card fills, and sidebar active background blocks across all screens.

### Web Client (`client/runtime/`)
- Separated App Launcher into **DER Modules**, **DER Apps**, and **DHIS2 Apps** (`catalogue.ts`, `DerAppLauncher.tsx`, `modules.ts`), preserving `(hostKind, appKey)` isolation so DHIS2 Capture (`?host=dhis2`) and DER Capture coexist.
- Deleted `HandoverDrawer.tsx`; added `handoverService.ts` (LAN HTTP + SSE + WebRTC DPP/1 P2P Vault + IndexedDB `listAll`), `DomainHandoverBar.tsx`, and full-width `HandoverQueue.tsx` (`/handovers`).
- Embedded domain-scoped Queue & Handovers on `DerHome.tsx` (`All | Aggregate | Events | Tracker`), `AggregateDatasetPicker.tsx` (`AGGREGATE`), `ProgramPicker.tsx` (`EVENT | TRACKER`), and `AppHost.tsx` (compact strip for embedded capture apps).
- Upgraded Session, Recent Work (single-line table + details view), Account Preferences, Change Password, DHIS2 Status (full connected central metadata), Network Status (peer mesh details), Sync Status, Storage, and Peers screens to flat fullscreen institutional layout.

### Native Android (`client/mobile/android/`)
- Wire lockstep: added `dataDomain`, `targetAppKey`, `targetEntityUid`, `workflowName` to `RunAdvancePayload.kt`.
- Added `/edge-api/v1/handovers/*` Retrofit API & DTOs (`DerApi.kt`), domain models (`Handover.kt`), and multi-protocol `HandoverRepository.kt` (LAN + persistent offline P2P vault + automatic `/p2p-receive` reconciliation wired to `WorkflowHandoffReceiver.kt`).
- Created zero-radius `DerHandoverSection.kt` and embedded domain-scoped Queue & Handovers on `HomeScreen.kt`, `DataEntryScreen.kt` (`AGGREGATE`), `CaptureScreen.kt` (`EVENT | TRACKER`), and the upgraded Handovers tab (`WorkflowScreen.kt`, `LauncherTiles.kt`, `DerShell.kt`).
