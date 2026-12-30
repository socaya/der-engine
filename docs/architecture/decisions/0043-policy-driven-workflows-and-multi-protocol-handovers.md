# ADR-0043: Policy-Driven Workflows and Multi-Protocol Domain Handovers

- **Status:** ACCEPTED
- **Date:** 2026-12-30
- **Supersedes / Extends:** ADR-0018, ADR-0022, ADR-0023, ADR-0026, ADR-0038, ADR-0041
- **Migrations:** `V145__workflow_policy_engine.sql`, `V146__workflow_handover_domain.sql`

## Context

Earlier DER workflow iterations required operators to launch a standalone Workflow Capture form runner and manually submit step contributions with explicit `X-DER-Device-Id` headers. In clinical settings, operators work directly inside native DHIS2 or DER data-capture apps (Aggregate Data Entry, Capture, eRegisters, mu-hiv-tracker, Android Data Entry / Capture) and expect DER workflows to govern access, advance runs automatically on save, hold data for supervisor approval when required, and route pending work to the next station without forcing duplicate form entry.

In addition, slide-over overlay drawers obscured capture tables and failed to separate aggregate, event, and tracker work queues.

## Decision

1. **Workflows as Data-Access & Handover Policies (`V145`)**:
   - Workflows bind to DHIS2 metadata (`DATA_SET`, `PROGRAM`, `PROGRAM_STAGE`, etc.) and define:
     - `enforcement_mode`: `STRICT` (403 on wrong device), `ADVISORY` (log warning, allow write), or `OPEN` (handover-only).
     - `sync_policy`: `IMMEDIATE`, `REQUIRE_APPROVAL`, or `ON_RUN_COMPLETE`.
     - `target_app_key`: deep-link target app (e.g., `data-entry`, `capture`, `eregisters`, `mu-hiv-tracker`).
     - `scope_reads`: optional org-unit / device read scoping.
   - `SessionDeviceBindingFilter` resolves the authenticated session's enrolled device automatically so unmodified DHIS2 apps work without custom headers.
   - `ImplicitWorkflowAdvancer` hooks committed DHIS2-emulator writes (`/api/dataValueSets`, `/api/dataValues`, `/api/events`, `/api/tracker`), records the step contribution, advances the run, holds journal entries when `sync_policy` requires approval, and emits a handover for the next step.

2. **Data-Domain Classification (`V146`)**:
   - `der.workflow_handover` carries `data_domain` (`AGGREGATE | EVENT | TRACKER`), derived automatically from the bound DataSet or Program (`WITHOUT_REGISTRATION` -> `EVENT`, `WITH_REGISTRATION` -> `TRACKER`).
   - `/edge-api/v1/handovers/{incoming,tracking}` accept `?domain=` and return `countsByDomain: { AGGREGATE, EVENT, TRACKER }`.

3. **Multi-Protocol Transport & Reconciliation**:
   - Handovers operate across three coordinated layers:
     1. **LAN Edge HTTP + SSE** (`/edge-api/v1/handovers/*` + `/edge-api/v1/workflows/queue/stream`).
     2. **WebRTC DPP/1 P2P Mesh** (`workflow:run-advance` frames carrying `dataDomain`, `targetAppKey`, `targetEntityUid` in lockstep between Web TypeScript `workflowHandoff.ts` and Android Kotlin `RunAdvancePayload.kt`).
     3. **Offline Persistent Vault** (Web IndexedDB / Vault + Android `SharedPreferences` vault) with automatic reconciliation to `/edge-api/v1/handovers/p2p-receive` upon LAN recovery.

4. **Non-Overlay Contextual UI (Web & Android)**:
   - Replaced the slide-over `HandoverDrawer` with:
     - Dedicated full-page `/handovers` workspace (Web) and Handovers tab (Android) with `Incoming | Tracking | Approvals` views and `All | Aggregate | Events | Tracker` domain tabs.
     - Inline domain-scoped **Queue & Handovers** strips on Home (all domains), Aggregate Data Entry (`AGGREGATE`), Capture / Programs (`EVENT`, `TRACKER`), and embedded DHIS2/DER capture apps (`AppHost.tsx` compact strip).

## Consequences

- Operators capture data in standard DHIS2/DER apps while DER silently enforces device ownership, gates supervisor approvals before central drain, and delivers domain-scoped handovers across LAN and P2P links.
- Legacy step-level `/edge-api/v1/workflows/queue` endpoints remain available for backward compatibility.
