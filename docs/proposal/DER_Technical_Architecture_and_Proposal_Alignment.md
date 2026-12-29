# DHIS2 Edge Runtime (DER): Comprehensive Technical Architecture, Features, Technologies & MSc Proposal v2.4 Alignment Review

**Project:** Conflict-Aware DHIS2 Edge Runtime (DER) for Offline-First Distributed Workflows  
**Programme:** MSc in Data Communications and Software Engineering (Option: Software Engineering) — Makerere University, CoCIS  
**Author:** Stephen Ocaya (Reg. No.: `2013/HD05/501U` | Student No.: `1400704918`)  
**Codebase Audited:** `der` monorepo — DER Server `2.3.124`, Admin UI `2.3.124`, Web Client PWA `2.3.124`, Android Native `0.2.6-alpha`, DHIS2 Edge Agent `1.4.0-alpha.9-SNAPSHOT` (HEAD `a8499a34` + DHIS2 24-App Compatibility Expansion)  
**Proposal Reviewed:** `DER_Proposal_v2.4_Complete_Makerere_CoCIS.docx` (Version v2.4, December 2026, 34 pages)  
**Date:** December 29, 2026

---

## 1. Executive Summary

This document serves two purposes for the Makerere University MSc Plan B Project Proposal:

1. **Authoritative Technical Reference:** Captures all implemented **architectural approaches, features, protocols, and pinned technologies** across the complete DHIS2 Edge Runtime (DER) ecosystem—spanning **DER Server**, **DER Embedded Admin UI**, **DER Web Client (PWA + SDK + Native/DHIS2 Apps)**, **DER Native Android Client**, **DHIS2 Edge Agent**, and **Linux Pilot Deployment Infrastructure**.
2. **Proposal v2.4 Alignment Audit:** Systematically compares every technical claim in the attached proposal (`DER_Proposal_v2.4_Complete_Makerere_CoCIS.docx`) against the actual implemented codebase, identifying **7 critical factual/technical discrepancies**, **6 major omitted/understated implemented capabilities**, and **5 structural/editorial defects**, together with **copy-ready replacement text** to bring the proposal into full alignment before defense/submission.

### Implemented Codebase Footprint (Verified from Source)

| Subsystem | Location | Version | Verified Implementation Scale |
| :--- | :--- | :--- | :--- |
| **DER Server** | `server/` | `2.3.124` | 610 main Java classes, 342 test classes (~2,990+ tests), 143 Flyway SQL migrations (`V001`–`V143`), 43 ADRs |
| **DER Embedded Admin UI** | `server/admin-ui/` | `2.3.124` | 258 TypeScript/TSX modules, 40+ operational screens served at `/admin/` |
| **DER Web Client (PWA + Apps + SDK)** | `client/runtime/`, `client/apps/`, `client/sdk/` | `2.3.124` / `0.1.0-alpha.1` | 171 runtime TS/TSX modules, 51 client-app TS/TSX modules (4 DER-native ESM apps), custom Service Worker, IndexedDB, DPP/1 WebRTC mesh |
| **DER Native Android Client** | `client/mobile/android/` | `0.2.6-alpha` (vCode 12) | 176 Kotlin files across 16 Gradle modules (`:app`, 8 `:core:*`, 7 `:feature:*`), Jetpack Compose, Room, WorkManager, native WebRTC DPP/1 |
| **Capacitor Mobile Shell** | `client/mobile/capacitor/` | `2.3.124` | Hybrid mobile packaging wrapper for the Web Client runtime |
| **DHIS2 Edge Agent** | `agent/` | `1.4.0-alpha.9-SNAPSHOT` | Central-side Spring Boot upstream broadcast & probe agent (ADR-0029) |
| **Deployment & Evaluation Harness** | `deployment/`, `scripts/evaluation/` | Pilot / Phase 08 | Debian `.deb` & tarball builders, systemd, Nginx, Coturn, Avahi, AppArmor, nftables, fail2ban, WireGuard, 39 evaluation/chaos/soak scripts |

---

## 2. Core Architectural & Engineering Approaches

DER is engineered as a **facility-scoped, offline-first, conflict-aware edge runtime** sitting between clinical workstations/tablets and an unmodified central DHIS2 server. Nine foundational engineering approaches define the system:

### 2.1 Local-First Edge Durability & Bidirectional Synchronization
- **Write-Locally-First Outbox Pattern:** All aggregate, event, tracker, relationship, enrolment-note, and dataset-completion writes commit atomically to the edge PostgreSQL 17 database and append an idempotent row to `der.operation_journal` (`OperationJournalEntry`), guaranteeing sub-second local responsiveness regardless of WAN state.
- **7-State Durable Journal Lifecycle:** Every queued mutation tracks deterministic state transitions through `PENDING` → `IN_FLIGHT` → `CENTRAL_ACCEPTED` | `CENTRAL_REJECTED` | `RETRYABLE` | `UNKNOWN_OUTCOME` | `CONFLICT_REVIEW`.
- **Uncertain Outcome Disambiguation & Crash Recovery:** When a WAN timeout or power loss leaves an operation `IN_FLIGHT`, `StuckInFlightReaperService` and `UncertainOutcomeResolver` verify authoritative state against central DHIS2 before retrying, preventing duplicate records or silent data loss.
- **Policy-Driven Outbound Drain & Bulk Publishing:** `SyncPolicyService` controls dispatch mode (`IMMEDIATE`, `BATCHED`, `SCHEDULED`, `MANUAL`), atomic mode (`SyncBulkAtomicMode`), and priority ordering via `BulkAggregatePublisher` and `BulkTrackerPublisher`.
- **Inbound Bidirectional Pull Reconciliation:** Unlike one-way sync buffers, `DataPullService` (`AggregatePuller`, `EventPuller`, `TrackerPuller`, `DataPullCursorRepository`) incrementally pulls central DHIS2 updates back to the edge, reconciling multi-site and central-authored edits with cursor provenance.
- **Scheduled Retention:** `JournalRetentionService` runs a daily cron sweep (`0 15 4 * * *`, default retention 90 days) with full audit logging (`JOURNAL_RETENTION_PURGE`).

### 2.2 Conflict-Aware Reconciliation & Three-Class Merge Protocol (ADR-0042)
DER handles concurrency across two complementary layers:
1. **Intra-Facility Workflow Conflict Detection (`ConflictDetector`):** Scans all contributions attached to a workflow run across three canonical identity shapes—`AGGREGATE_CELL` (`DE, CoC, AOC, OU, period`), `EVENT_DATA_VALUE` (`event, DE`), and `TEI_ATTRIBUTE` (`trackedEntity, attribute`). Identical concurrent writes auto-deduplicate; divergent writes emit `PENDING_REVIEW` rows in `der.workflow_conflict` that block run compilation until resolved (`RESOLVED_MANUALLY` or `DISMISSED`), after which `WorkflowCompiler` deterministically applies human-chosen values.
2. **Three-Class Peer Merge Policy (`MergeDispatcher` & `MergePolicyClass`, V139–V141):** Incoming P2P operations carrying an optional DPP/1 `mergeHint` (`logicalKey`, `clientTimestamp`, optional `prevRevision`, `numericValue`) are dispatched per entity type:
   - **`LWW` (Last-Write-Wins):** Compares ISO-8601 `clientTimestamp` with deterministic UUID tie-breaking (`LogicalHeadRepository`); displaced operations are preserved in `historic_divergence` for auditability rather than silently discarded.
   - **`COMMUTATIVE` (Auto-Sum):** Folds numeric aggregate counters (`BigDecimal`) into a running sum (`CommutativeHeadRepository`) while recording every contributing operation in `merge_provenance`.
   - **`MANUAL` (Default Fallback):** Routes divergent writes to `ConflictReviewService` for operator inspection and side-by-side resolution.
3. **Central Authority Preservation:** Central DHIS2 remains the system of record; edge merges never silently override central rejections (`CENTRAL_REJECTED` / `CONFLICT_REVIEW`).

### 2.3 DAG-Structured Distributed Workflows (ADR-0018, ADR-0022–0026, ADR-0036)
- Clinical processes spanning multiple service points (e.g., Triage → Consultation → Laboratory → Pharmacy, or ANC/Maternity handoffs) are modeled as versioned **Capture Workflows** (`CaptureWorkflow`, `CaptureWorkflowStep`, `CaptureWorkflowField`) linked by `COMPLETES_BEFORE` directed acyclic graph (DAG) dependencies (`CaptureWorkflowDependency`).
- **Run Lifecycle:** Each patient visit or case executes as a `CaptureWorkflowRun` bound to a `businessKey`, transitioning through `OPEN`, `AWAITING`, `COMPLETED`, and `REJECTED` states, with `blockingReason` tracking (e.g., `DEVICE_REVOKED` via `WorkflowAssignmentReconciler`).
- **Device & Role Ownership Enforcement:** `DeviceOwnerEnforcementInterceptor` binds steps to designated `owner_device_id` and `owner_role`, emitting real-time Server-Sent Events (SSE) via `WorkflowInboxStream`, `WorkflowQueueStream`, and `WorkflowPrefetchStream`.
- **Progressive Validation & Compilation:** `ProgressiveValidator` executes DHIS2 program rules (`ProgramRuleEvaluator`) and aggregate validation rules (`ValidationRuleEvaluator`) incrementally as each step submits; once all DAG prerequisites clear and conflicts resolve, `WorkflowCompiler` compiles canonical contributions into standard DHIS2 payloads for the outbound journal.
- **Chain-via-Hub Referrals (ADR-0027):** Journal entries carry optional `nextHopOrgUnitUid` (`ReferralPayloadEncoder`, `JournalReferralController`) to support inter-facility referral handoffs through a district/regional hub.

### 2.4 Peer-to-Peer Bounded Continuity via DPP/1 over WebRTC (ADR-0038)
When the facility edge server itself is temporarily offline (power failure, hardware fault, or maintenance), authorised clinic devices sustain workflow handoffs over the local Wi-Fi/LAN:
- **DER Peer Protocol v1 (`DPP/1`):** A versioned, capability-negotiated, run-aware JSON frame protocol (`HELLO`, `WELCOME`, `DATA`, `ACK`, `NACK`, `RELAY`, `BYE`) over ordered WebRTC DataChannels, supporting 4 resource namespaces: `workflow`, `journal`, `metadata`, and `control`.
- **Automatic Baton Passing (`workflow.run-advance`):** Devices advertise owned `step_id`s in `HELLO` frames; completed step contributions are automatically routed directly to the next step's owner device, multi-hop relayed (`RELAY`, default `ttl = 3`) through intermediate mesh peers, or queued in `workflow_import_inbox`.
- **Zero-Broker Transitive Signaling & Coturn:** Supports HTTP broker signaling when the edge server is up, one-hop mesh signaling relay (`control.signal-relay`) when the broker is down, and on-premise **Coturn** STUN/TURN (`deployment/coturn`) for NAT/VLAN traversal.
- **Discovery:** Server-side **JmDNS 3.5.9** (`MdnsResponder`) + Linux **Avahi** (`der.service`), Android **NSD/mDNS** (`NsdServerDiscovery`, `NsdPeerDiscovery`), and **QR-code HTTPS/enrolment fallback**.
- **Offline Peer Trust & Deduplication (`peerAuth.ts`):** Clients cache server-signed `PeerAttestation` envelopes (carrying `deviceId`, `userId`, `roles`, `boundOrgUnitId`, `expiresAt`, Ed25519 signature) while online; during edge-server loss, peers verify facility OU-binding, expiry, and signatures locally before admitting any frame, with persistent `operationId` deduplication surviving reloads.

### 2.5 Hybrid App Hosting (`DER_ESM` + `DHIS2_IFRAME`) & 24-App Web API Emulator
DER avoids forcing facilities to abandon existing DHIS2 applications while still enabling offline-native DER apps:
- **Dual Host Dispatch (`AppHost.tsx`, ADR-0005 & ADR-0037):**
  - **`DER_ESM` (Native DER Apps):** Bundled ES modules cryptographically verified via **SHA-256 + Ed25519** (`@noble/curves`, `@noble/hashes`) against `/edge-api/v1/apps/signing-key`, cached in IndexedDB, and dynamically imported via Blob URLs.
  - **`DHIS2_IFRAME` (Official & Custom DHIS2 Apps):** Unmodified DHIS2 apps served from `/dhis-web-<appKey>/` inside same-origin sandboxed iframes (`X-Frame-Options: SAMEORIGIN`) with crash-boundary capture and unified session chrome.
- **Version-Adaptive DHIS2 Compatibility Engine (`integration/dhis2/`):** Dynamically probes the upstream central DHIS2 instance and activates version-specific profiles (**DHIS2 2.41, 2.42, 2.43, and 2.44+**, via `V241Profile`–`V244Profile`) with continuous schema drift inspection (`DriftInspector`).
- **Comprehensive Local DHIS2 Web API Emulator (57 Java classes):** Supports all **24 official DHIS2 core apps** locally—including Data Entry, Capture, Aggregate Data Entry, Data Visualizer, Maps, Dashboard, Reports, Maintenance, Users, Import/Export, App Management, Data Quality, Data Administration, Scheduler, Messaging, Settings, Usage Analytics, Line Listing, Interpretation, and Android Settings—exposing `/api/metadata`, `/api/schemas` (50+ entity types), `/api/dataValueSets`, `/api/dataValues`, `/api/completeDataSetRegistrations`, `/api/tracker/*`, `/api/events`, `/api/trackedEntityInstances`, `/api/relationships`, `/api/analytics`, `/api/analytics/events`, `/api/geoFeatures`, `/api/dataStore`, `/api/userDataStore`, `/api/systemSettings`, `/api/userSettings`, `/api/visualizations`, `/api/dashboards`, `/api/maps`, `/api/reports`, `/api/messageConversations`, `/api/interpretations`, `/api/maintenance`, and `/api/jobConfigurations`.

### 2.6 Local Rule & Validation Execution Engine
- **Custom Lexer/Parser/AST Engine (`validation/`):** `RuleLexer`, `RuleParser`, `RuleAst`, `RuleExpressionEvaluator`, and `D2Functions` evaluate DHIS2 expressions offline without a JVM script engine or external runtime.
- **Aggregate Validation (`ValidationRuleEvaluator`):** Evaluates `equal_to`, `not_equal_to`, `less_than`, `less_than_or_equal_to`, `greater_than`, `greater_than_or_equal_to`, plus functions (`greatest`, `least`, `avg`, `median`, `log`, `if`) and compulsory/exclusive pair semantics.
- **Program Rules (`ProgramRuleEvaluator`):** Evaluates 17 DHIS2 action types: `ASSIGN`, `SHOWERROR`, `SHOWERRORONCOMPLETE`, `SHOWWARNING`, `WARNINGONCOMPLETE`, `WARNONCOMPLETION_ON_FIELD`, `SETMANDATORYFIELD`, `HIDEFIELD`, `HIDESECTION`, `HIDEPROGRAMSTAGE`, `CREATEEVENT`, `DISPLAYTEXT`, `DISPLAYKEYVALUEPAIR`, `HIDEOPTION`, `HIDEOPTIONGROUP`, `SHOWOPTIONGROUP`, `SENDMESSAGE`, and `SCHEDULEMESSAGE`.
- **On-Device Android Parity (`:core:rules`):** Native Kotlin `Expression.kt`, `RuleEngine.kt`, and `Validation.kt` mirror rule evaluation directly on Android tablets even without reaching the edge server.

### 2.7 Zero-Trust Edge Security & Offline Identity Governance
- **Offline-Capable Local Authentication (`AuthenticationService`, `PasswordHasher`):** Verifies credentials locally using **Argon2id** (`v=19, m=65536, t=3, p=1`) with constant-time dummy verifier execution to eliminate user-enumeration timing side channels, plus per-IP (30/min) and per-user (10/min) rate limiting and structured `AUTH_FAIL` logs consumed by `fail2ban`.
- **Opaque Server-Side Sessions (`SessionIssuer`, `EdgeSessionRepository`):** Issues 256-bit cryptographically random tokens stored as **SHA-256 digests** in PostgreSQL (`der.edge_session`) and delivered via `HttpOnly; SameSite=Strict` `DER_SESSION` cookies (default TTL: **4 hours**, configurable).
- **Offline Auth Governance Gates:**
  - *First-Time-Offline Policy (FR-02-07):* Configurable tiers (`REQUIRE_ONLINE_FIRST` default, `BOOTSTRAP_ONLY`, `DISABLED`).
  - *Offline Credential-Age Gate (FR-02-06):* Enforces periodic central witness freshness (default **30 days**).
  - *Clock-Drift Guard (FR-02-10):* Detects dangerous device/server clock skew (default threshold `60,000 ms`, default action `REVOKE_SESSION`).
- **Internal Ed25519 CA & Device Trust (Phase N2 / V032 / ADR-0019):** Singleton on-edge Ed25519 CA (`der.network_ca`) signs device enrolment attestations exchanged via 30-minute single-use tokens/QR codes (`der.network_enrol_token`). `DeviceApprovalInterceptor` gates app access and writes on `network_client.trust = APPROVED` and single-OU device binding (ADR-0015).
- **Fine-Grained RBAC, TOTP MFA & Break-Glass:** Authority-based access control (`der.<module>.<verb>` via `AuthorityCatalog` + custom roles), TOTP multi-factor authentication (`TotpService`, `MfaController`), audited physical-presence break-glass recovery (`BreakGlassService` reading `/var/lib/der/break-glass.token`), PII masking (`PiiMasking`), and cryptographic secret enveloping (`SecretEnvelope`).

### 2.8 Custom Columnar On-Edge Analytics Engine (`analytics/`)
Beyond standard DHIS2 `/api/analytics` emulation, DER ships a dedicated high-throughput edge analytics engine:
- **Columnar Storage & Compression (`analytics/column/`):** Bit-packed, Delta, Run-Length (RLE), and Dictionary column codecs compressed with **LZ4 (`lz4-java`)** and **Zstandard (`zstd-jni`)**.
- **Execution & Reliability (`analytics/{engine,expression,dlq,reconciliation,publication,distributed,replay,drilldown}/`):** Expression evaluator, memory-bounded query governor with disk spill store, pre-aggregation materializer, live incremental ingester, dead-letter queue (DLQ), central reconciliation, drill-down queries, and publication pipelines.

### 2.9 Operational Resilience, Backup/PITR & Hardened Linux Packaging
- **Encrypted Backups & Point-in-Time Recovery (`sync/backup/`):** `BackupWorker`, `BackupEncryption`, `RemoteArchiveEncryption`, `WalArchiveService`, `BackupIntegrityService`, `BackupVerificationService`, and `RestoreWorker` support automated encrypted local/remote archives and PostgreSQL WAL-based PITR.
- **Hardened Pilot Appliance (`deployment/pilot/`):** Shipped as `.deb` packages and tarballs with `systemd` units (`der-server.service`, `der-wg0.service` WireGuard VPN), **AppArmor** confinement (`opt.der.der-server`), **nftables** local-TLS firewall rules, **fail2ban** jails, **Nginx** reverse proxy, **Avahi** mDNS announcement, and scripted `install.sh` / `upgrade.sh` / `rollback.sh` / `smoke_test.sh`.

---

## 3. Complete Feature Inventory by Subsystem

### 3.1 DER Server (`server/`, v2.3.124)

| Domain | Key Implemented Features |
| :--- | :--- |
| **Security & Identity** | Local Argon2id sign-in, 256-bit SHA-256-hashed `DER_SESSION` cookies (4h default TTL), TOTP MFA, custom RBAC authorities, first-time-offline & 30-day offline credential-age gates, clock-drift guard, break-glass host-token recovery, tamper-evident audit log & verifier, PII masking |
| **Device & Network Mesh** | Internal Ed25519 CA (`der.network_ca`), 30-min QR/token enrolment, `APPROVED`/`PENDING`/`REVOKED` device lifecycle, single-OU binding, JmDNS responder, WebRTC signaling & ICE/Coturn config controller, PeerAttestation minting, peer revocation & mesh status APIs |
| **Metadata & Versioning** | Full/incremental DHIS2 metadata snapshot import, versioned snapshot diffing, DHIS2 2.41–2.44+ compatibility profiles, capability matrix, upstream schema drift detector, category/org-unit/period resolvers, legacy custom-form asset hosting |
| **Data Capture & Validation** | Aggregate data values & dataset completion, single-event capture, tracker (TEIs, enrolments, stage events, relationships, notes), auto-saved drafts, progressive DHIS2 validation & 17-action program rule evaluation |
| **Distributed Workflows** | Versioned workflow authoring & compiler, `COMPLETES_BEFORE` DAG enforcement, run coordinator (`OPEN`/`AWAITING`/`COMPLETED`/`REJECTED`), step ownership enforcement, SSE inbox/queue/prefetch streams, composite workflow kinds, workflow conflict detector & manual resolution, workflow import inbox |
| **Sync, Journal & Merge** | 7-state `operation_journal`, bulk aggregate/tracker publishers, `UncertainOutcomeResolver`, stuck-in-flight & central-rejected reapers, configurable sync policies, 3-class P2P merge dispatcher (`LWW`, `COMMUTATIVE`, `MANUAL`) with historic divergence & merge provenance, bidirectional inbound `DataPullService`, chain-via-hub referrals, 90-day retention purge |
| **DHIS2 Web API Emulator** | 57-class local emulator supporting all 24 official DHIS2 core apps, `/api/schemas` (50+ types), `/api/dataStore`, `/api/userDataStore`, `/api/analytics`, `/api/geoFeatures`, `/api/visualizations`, `/api/dashboards`, `/api/maps`, `/api/reports`, `/api/messageConversations`, `/api/interpretations`, `/api/maintenance`, `/api/jobConfigurations` |
| **Columnar Analytics Engine** | BitPacked/Delta/RLE/Dictionary columnar store, LZ4/Zstd codecs, query governor, spill store, pre-aggregation, live ingester, DLQ, reconciliation, distributed analytics, benchmark suite |
| **Operations & Governance** | Quartz scheduled jobs, encrypted backups, WAL archiving & PITR restore, Prometheus/Micrometer telemetry (`/actuator/prometheus`), preflight readiness checks, device messaging, app catalogue signing & bundle distribution, login branding settings, packaging & provisioning APIs |

### 3.2 DER Embedded Admin UI (`server/admin-ui/`, v2.3.124)
Served directly from the DER Server at `/admin/`, providing 40+ administrative screens organized across operational workspaces:
- **System & Overview:** `Dashboard`, `SystemOverview`, `SystemInformation`, `SystemOps`, `Hardware`, `Network`, `LoginAppearance`, `OnboardingTour`, `AdminTasks`, `Testing`.
- **Devices & Mesh:** `Fleet`, `DeviceFleet`, `DevicesScreen`, `DeviceDetail`, `Approvals`, `DeviceMessaging`, `MeshTopology`.
- **DHIS2 & Metadata:** `Dhis2Overview`, `CompatMatrix`, `CompatInspector`, `DriftInspector`, `Metadata`, `SnapshotList`, `SnapshotDiff`, `AppCatalogue`, `SystemApps`, `RelationshipDiagnostics`, `RelationshipTypeAliases`, `CompositeKindCatalogue`.
- **Data & Sync:** `DataManagement`, `DataAggregate` (+ Detail), `DataEvents` (+ Detail), `DataTracker` (+ TEI Detail), `DataQueues`, `Referrals`, `SyncOverview`, `SyncHistory`, `SyncPolicyScreen`, `WorkerHealth`, `AttentionList`/`AttentionDetail`, `ConflictHistory`, `ConflictPolicyScreen`, `MergePolicy`.
- **Workflows:** `WorkflowForm` (wizard + metadata), `WorkflowQueue`, `WorkflowRunDetail`, `WorkflowActivity`, `WorkflowMonitoring`, `WorkflowPeers`, `WorkflowPeerExchange`, `WorkflowImportInbox`, `RunValidation`, `ReassignDeviceModal`.
- **Access, Analytics & Resilience:** `UsersDashboard`, `UserScope`, `Dhis2Mappings`, `AuditLog`, `Compliance`, `DerAnalyticsEngine`, `MetricsAnalytics`, `BackupRestore`, `Packaging`.

### 3.3 DER Web Client PWA, SDK & Native Apps (`client/`, v2.3.124)
- **Offline-First PWA Shell (`client/runtime/`):** Installable Web App Manifest (`manifest.webmanifest`), custom Service Worker (`public/sw.js`) with precaching and network-first/cache-fallback routing, and IndexedDB persistence (`idb` 8.0.4) for offline queues, metadata caches, drafts, and verified app bundles.
- **Hybrid App Dispatcher (`AppHost.tsx`):** Seamlessly launches both Ed25519-signed `DER_ESM` apps and sandboxed `DHIS2_IFRAME` official/custom DHIS2 web apps inside unified navigation and authentication chrome.
- **Client P2P Mesh (`src/p2p/`):** Full `DerPeerProtocol` (`DPP/1`) engine (`derPeerProtocol.ts`, `mesh.ts`, `peerConnection.ts`, `peerSignaling.ts`, `peerAuth.ts`, `peerProjection.ts`) with four replicators/handlers (`workflowHandoff`, `workflowReplicator`, `journalReplicator`, `metadataSyncReplicator`), SSE contribution bridge, and `DevicePeers` management screen.
- **Offline Queue & PDF Exports:** Dedicated `OfflineQueue` screen for inspecting/retrying local writes; client-side report/form PDF export via `jspdf`, `pdf-lib`, and `html2canvas`.
- **DER App SDK (`client/sdk/`, `@der/app-sdk`):** Shared TypeScript contract and hooks for authoring signed `DER_ESM` clinical apps.
- **4 Built-In DER-Native Apps (`client/apps/`):**
  1. `data-entry` — Aggregate dataset capture (standard, section, and legacy DHIS2 custom forms via `/legacy-custom-forms/**`).
  2. `capture` — Single-event and full tracker capture (TEI registration, enrolment, stage events, relationships, notes).
  3. `workflow-capture` — Step-aware distributed workflow capture bound to service-point runs, live inbox/queue, and progressive validation.
  4. `analytics` — Local facility summary visualizations and indicator views backed by the edge analytics engine.

### 3.4 DER Native Android Client (`client/mobile/android/`, `org.der.android` v0.2.6-alpha)
A full 16-module native Kotlin + Jetpack Compose application (`minSdk = 24`, `targetSdk = 35`, `compileSdk = 35`):
- **8 Core Modules (`:core:*`):**
  - `:core:auth` — Local session repository, device enrolment (`EnrolmentRepository`), operator scope, PIN hashing (`PinHasher`), Biometric unlock (`BiometricPreference`), appearance settings.
  - `:core:data` — Room 2.6.1 SQLite local database, Retrofit 2.11 + OkHttp 4.12 + `kotlinx.serialization` API clients.
  - `:core:domain` — Pure Kotlin domain models for datasets, programs, tracker entities, workflows, and sync records.
  - `:core:design` — Material 3 Jetpack Compose design system components and theming.
  - `:core:offline` — Offline connectivity state and local-first write orchestration.
  - `:core:sync` — WorkManager 2.10 background sync workers, journal outbox drain, metadata cache refresh.
  - `:core:p2p` — Native WebRTC (`125.6422.07`) `DPP/1` peer mesh (`DppFrame`, `PeerMesh`, `WebRtcPeerMesh`, `PeerSession`, `RunAdvancePayload`, `SignallingClient`, `IceServerFetcher`) + Android NSD/mDNS discovery (`NsdServerDiscovery`, `NsdPeerDiscovery`).
  - `:core:rules` — Native Kotlin DHIS2 expression and validation/program rule engine (`Expression`, `RuleEngine`, `RuleModel`, `Validation`).
- **7 Feature Modules (`:feature:*`):** `:feature:dataentry` (section-table aggregate forms), `:feature:capture` (events & tracker), `:feature:workflow` (service-point DAG step queues & handoffs), `:feature:dashboard` (facility summary), `:feature:approvals` (device & conflict approvals), `:feature:devices` (peer & fleet status), `:feature:settings` (server discovery, QR/ML Kit barcode enrolment, sync, security).
- **App Shell (`:app`):** Single-activity Compose navigation, QR/barcode scanner (ML Kit `17.3.0`), Peers UI (`PeersViewModel`), Sync tabs, and WebView fallback host for custom DHIS2 web apps.

### 3.5 DHIS2 Edge Agent (`agent/`, `dhis2-edge-agent` v1.4.0-alpha.9-SNAPSHOT)
Lightweight Spring Boot 3.3.8 / Java 21 companion service deployed alongside or peering with central DHIS2 (ADR-0029) to broadcast upstream metadata/data-change notifications to connected DER edges, reducing polling overhead and accelerating metadata drift detection.

---

## 4. Complete Technology Stack Matrix (Verified Pinned Versions)

| Layer | Component | Verified Technology & Exact Version | Role in DER |
| :--- | :--- | :--- | :--- |
| **Backend Server** | Language & Runtime | Java 21 (LTS) | Primary server & agent runtime |
| | Application Framework | Spring Boot `3.3.8` (Web, Security, JDBC, Actuator, Quartz) | REST APIs, DHIS2 emulator, security filter chain, scheduling |
| | Primary Database | PostgreSQL 17 + Flyway (`143` SQL migrations, `V001`–`V143`) | Durable local state, operation journal, workflow DAGs, audit log |
| | Cryptography & Security | Bouncy Castle `1.78.1`, JDK Ed25519 CA, Argon2id (`m=65536,t=3,p=1`), SHA-256 opaque cookies, TOTP | Password hashing, internal device CA, bundle signing, backup encryption, MFA |
| | Discovery & Real-Time | JmDNS `3.5.9`, Spring SSE (`SseEmitter`), WebRTC signaling | Zero-config LAN discovery, live workflow streams, P2P session setup |
| | Analytics Compression | `zstd-jni`, `lz4-java` | Columnar analytics block compression & fast decompression |
| | Observability & QA | Micrometer + Prometheus, JUnit 5, Testcontainers, JaCoCo, Checkstyle, SpotBugs | Metrics export, 2,990+ tests, strict static analysis gates |
| **Web Client PWA** | Core UI & Build | React `18.3.1`, TypeScript `~5.6.3`, Vite `5.4.15`, React Router `6.30.6` | Offline-first SPA shell, hybrid app host, 4 native DER apps |
| | DHIS2 Integration | `@dhis2/app-runtime` `^3.12.0`, `@dhis2/ui` `^10.5.6` | Native compatibility with DHIS2 UI/data-engine patterns |
| | Offline Storage & Crypto | `idb` `^8.0.4`, Custom Service Worker (`sw.js`), `@noble/curves` `^2.4.0`, `@noble/hashes` `^2.4.0` | IndexedDB persistence, asset precaching, Ed25519/SHA-256 bundle verification |
| | P2P & Document Export | Browser WebRTC DataChannels (`DPP/1`), `jspdf` `^4.2.1`, `pdf-lib` `^1.17.1`, `html2canvas` `^1.4.1` | Server-loss P2P workflow mesh, client-side PDF exports |
| | Testing & Accessibility | Vitest `^2.1.9`, Testing Library, `fake-indexeddb`, Playwright `^1.48.2`, `@axe-core/playwright` | Unit, IndexedDB, E2E, and WCAG accessibility tests |
| **Embedded Admin UI** | Core Stack | React `18.3`, TypeScript `5.6`, Vite `5.4`, Vitest, Axe | 40+ fleet, sync, workflow, conflict, analytics, and backup consoles |
| **Native Android** | Language & UI | Kotlin `2.0.21`, AGP `8.7.2`, KSP `2.0.21-1.0.28`, Jetpack Compose BOM `2024.11.00`, Material 3 `1.3.1`, Navigation `2.8.4` | Modern declarative native UI across 16 Gradle modules (`minSdk 24`, `targetSdk 35`) |
| | DI, Storage & Background | Hilt `2.52`, Room `2.6.1`, DataStore `1.1.1`, WorkManager `2.10.0`, Coroutines `1.9.0` | Offline SQLite persistence, reliable background sync, DI |
| | Networking & P2P | Retrofit `2.11.0`, OkHttp `4.12.0`, `kotlinx.serialization` `1.7.3`, WebRTC `125.6422.07`, Android NSD | Typed REST sync, native DPP/1 peer mesh, LAN mDNS discovery |
| | Device Capabilities | ML Kit Barcode `17.3.0`, AndroidX Biometric `1.1.0`, Timber `5.0.1` | QR device enrolment, biometric/PIN local unlock, diagnostics |
| **Edge Agent** | Central Companion | Java 21, Spring Boot `3.3.8` (`dhis2-edge-agent`) | Upstream broadcast notifications from central DHIS2 (ADR-0029) |
| **Deployment & Ops** | Linux Appliance Stack | Nginx, Coturn STUN/TURN, Avahi mDNS, systemd, WireGuard (`der-wg0`), AppArmor, nftables, fail2ban, `.deb` / tarball | Hardened single-site health facility deployment & automated rollback |
| **Evaluation Harness** | Experimental Suite | Python 3.11, Node.js (`.mjs`), Bash (`scripts/evaluation/` — 39 scripts) | Fault injection (`wan_fault_proxy.py`), chaos, 72h soak, NFR budgets, proposal experiments |

---

## 5. Proposal v2.4 Alignment Audit (Attached Document vs. Implemented Codebase)

Every technical assertion in `DER_Proposal_v2.4_Complete_Makerere_CoCIS.docx` (34 pages) was cross-checked line-by-line against the repository. Findings are grouped by severity.

### 5.1 Master Alignment Gap Summary Table

| ID | Proposal Location | Proposal v2.4 Statement | Actual Implemented Codebase | Severity | Required Action |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **A-1** | §3.4 (p. 14) | *"Java 21, **Spring Boot 3.5**, and PostgreSQL 17"* | **`Spring Boot 3.3.8`** in both `server/pom.xml` and `agent/pom.xml` (with Java 21 & PostgreSQL 17) | **CRITICAL MISMATCH** | Update to `Spring Boot 3.3.8` (or upgrade project & re-test if 3.5 is specifically intended; updating text is strongly recommended). |
| **A-2** | §3.4 (p. 15) | *"Online sign-in issues a **90-minute device-bound JWT** constrained by cached DHIS2 sharing, with **no offline renewal**."* | **Local Argon2id offline sign-in** (FR-02-01) issuing **256-bit opaque random tokens** stored as SHA-256 hashes in `der.edge_session` via `HttpOnly; SameSite=Strict` `DER_SESSION` cookies (**4-hour default TTL**), governed by `REQUIRE_ONLINE_FIRST` & **30-day offline credential-age gate**, plus TOTP MFA & break-glass. No JWTs exist. | **CRITICAL MISMATCH** | Rewrite the authentication paragraph in §3.4 to accurately describe Argon2id local verification, opaque SHA-256 session cookies (4h TTL), offline credential freshness window (30 days), and device approval. |
| **A-3** | §3.4 (p. 15) | *"**Mutual TLS**—combining a pinned site certificate chain with **Nginx client certificates**—prevents connections to rogue servers."* | Nginx config (`der-edge.conf`) does **not** use `ssl_client_certificate` client mTLS; TLS is server-side HTTPS. Device cryptographic trust is implemented via an **internal Ed25519 CA (`der.network_ca`, V032)** signing per-device enrolment attestations (via 30-min QR/tokens), SHA-256 fingerprint revocation, `DeviceApprovalInterceptor`, and server-signed offline **PeerAttestations**. | **CRITICAL MISMATCH** | Replace "Nginx client certificates / Mutual TLS" with "TLS transport combined with an internal Ed25519 Device CA, single-use QR/token enrolment, explicit administrator device approval, and signed offline PeerAttestations." |
| **A-4** | §3.4 (p. 15) | *"per-object revision counters and **Hybrid Logical Clocks (HLCs)**"* + 3-way `(B, C, P)` merge | **No HLC class exists in the codebase.** Implemented mechanisms are: (1) `ConflictDetector` scanning `AGGREGATE_CELL`, `EVENT_DATA_VALUE`, `TEI_ATTRIBUTE` across workflow contributions; (2) **ADR-0042 Three-Class Merge Protocol** (`LWW` using ISO-8601 `clientTimestamp` + deterministic UUID tie-breaker & `historic_divergence`; `COMMUTATIVE` numeric auto-sum with `merge_provenance`; `MANUAL` conflict review) with optional `prevRevision` hints and a `60s` clock-drift guard. | **CRITICAL MISMATCH** | Align §3.4 (and Abstract/§1.3 if mentioned) to describe `ConflictDetector` + ADR-0042 three-class merge (`LWW`, `COMMUTATIVE`, `MANUAL`) with `clientTimestamp`, optional `prevRevision`, and clock-drift protection—or clarify HLC as future/theoretical comparison only. |
| **A-5** | §3.4 (p. 17) | Journal states: `PENDING`, `IN_FLIGHT`, **`VERIFIED_COMMITTED`**, **`FAILED`**; **30-day compaction** | **`OperationJournalEntry.State`** implements **7 states**: `PENDING`, `IN_FLIGHT`, `CENTRAL_ACCEPTED`, `CENTRAL_REJECTED`, `RETRYABLE`, `UNKNOWN_OUTCOME`, `CONFLICT_REVIEW` across 8 entity types, with `UncertainOutcomeResolver` and **90-day default retention purge** (`der.journal.retention-days: 90`). | **CRITICAL MISMATCH** | Update §3.4 journal state machine and retention window to match the exact 7-state lifecycle and configurable retention policy (default 90 days). |
| **A-6** | Abstract (p. iii), §1.4 (p. 3), §3.4 (pp. 14, 17–18), Ref [5] | Targets **DHIS2 v2.43 / v2.43.3** exclusively; cites baseline `DER 2.3.124 (commit cd265e35)` | Implements a **version-adaptive compatibility engine supporting DHIS2 2.41–2.44+** (`V241Profile`–`V244Profile`); current repo HEAD is **`a8499a34`** (plus 24-app compatibility updates) while version remains `2.3.124`. | **HIGH MISMATCH** | State that DER supports DHIS2 `2.41–2.44+` via version profiles, while **DHIS2 v2.43.3** is pinned as the controlled reference instance for MSc benchmarking; update commit reference. |
| **A-7** | Table 1.1 (p. 3), §3.4 (p. 15) | Lists action **`ERRORONCOMPLETE`**; uses **`PROVISIONALLY_VALIDATED_LOCAL`** / **`AUTHORITATIVELY_VALIDATED_CENTRAL`** | `ProgramRuleEvaluator` implements **`SHOWERRORONCOMPLETE`** (and additionally `WARNONCOMPLETION_ON_FIELD`). Validation status maps to local `ProgressiveValidator` pass vs. journal `CENTRAL_ACCEPTED` / `CENTRAL_REJECTED`. | **MODERATE MISMATCH** | Correct `ERRORONCOMPLETE` → `SHOWERRORONCOMPLETE` in Table 1.1 and explicitly note that `PROVISIONALLY_VALIDATED_LOCAL` / `AUTHORITATIVELY_VALIDATED_CENTRAL` are conceptual tiers realized via local validation + journal states. |
| **B-1** | Abstract (p. iii), Fig. 1.1 (p. 6), §3.4 (pp. 14–15) | Describes **only a React/TypeScript PWA** running on Android tablets/PCs | Codebase includes a full **16-module Native Android App (`org.der.android`, v0.2.6-alpha, 176 Kotlin files)** with Compose, Room, WorkManager, native WebRTC `DPP/1`, NSD/mDNS, ML Kit QR, Biometrics, and on-device rules—plus a Capacitor shell. | **MAJOR OMISSION** | Add the Native Android Client to Abstract, Figure 1.1, and §3.4 (explicitly stating which client(s) are evaluated in the MSc experiments vs. delivered in the platform). |
| **B-2** | §1.4 (pp. 3–4), Table 1.1, Table 3.3 (p. 16) | Excludes metadata/admin/analytics; lists ~10 local API endpoints | Implements an **Embedded Admin UI (40+ screens at `/admin/`)**, a **57-class DHIS2 Emulator covering all 24 official DHIS2 core apps**, hybrid **`DER_ESM` + `DHIS2_IFRAME`** app hosting, and a **custom columnar on-edge analytics engine** (LZ4/Zstd). | **MAJOR UNDERSTATEMENT** | Introduce a clear **"Platform Capabilities vs. Study Evaluation Scope"** subsection in §1.4 so the proposal claims credit for the full implemented system while keeping MSc empirical evaluation cleanly bounded. |
| **B-3** | §3.4 (pp. 14–17) | Focuses on outbound journal drain; omits inbound data pull, PITR backups, Coturn, and Central Edge Agent | Implements **bidirectional `DataPullService`**, **encrypted backups + WAL PITR**, **Coturn STUN/TURN**, **chain-via-hub referrals**, **TOTP MFA + break-glass**, and **`dhis2-edge-agent` (ADR-0029)**. | **MODERATE OMISSION** | Add a concise Operations, Inbound Reconciliation & Supporting Components paragraph in §3.4. |
| **C-1** | Page 2 | Entirely **blank page** between cover page and Declaration | Formatting artifact in DOCX export | **EDITORIAL** | Remove stray page/section break before Declaration. |
| **C-2** | Page iv (TOC) | Literal Word placeholder: *(Right-click and select 'Update Field' in Microsoft Word to populate page numbers.)* | Un-updated TOC field | **EDITORIAL** | Right-click → Update Entire Table in Word before PDF export. |
| **C-3** | Page iv & Page 34 | List of Tables cites **Table B1: Indicative Project Budget** (Appendix B), but document ends at Page 34 (Appendix A: Work Plan) | Appendix B missing from file | **CRITICAL EDITORIAL** | Add Appendix B with Table B1 (Indicative Project Budget) or remove the broken entry from the List of Tables. |
| **C-4** | Pages ii, 4, 16 | Stretched full-justification on supervisor names (p. ii); awkward word wrap `/api/completeDataSetRegistratio\nns` (p. 4); spaced URLs in Table 3.3 (p. 16) | Table column width / justification settings | **EDITORIAL** | Left-align table cells and supervisor signature block; widen API endpoint columns or wrap at `/`. |

---

### 5.2 Detailed Section-by-Section Alignment Guidance & Copy-Ready Updates

#### 1. Abstract (p. iii) — Recommended Alignment
- **Current issue:** Mentions only *"progressive web application (PWA) clients"* and targets only *"DHIS2 v2.43"*, omitting the native Android client, three-class merge policy, and version-adaptive compatibility.
- **Copy-ready replacement sentences (for middle of Abstract):**
  > *"DER pairs a facility-scoped on-site edge server (Java 21, Spring Boot 3.3.8, PostgreSQL 17) with dual offline-capable clients—a React/TypeScript Progressive Web Application (PWA) supporting hybrid native (`DER_ESM`) and sandboxed DHIS2 (`DHIS2_IFRAME`) apps, and a modular native Android client (Kotlin/Jetpack Compose)—plus an embedded web administration console. While the runtime supports DHIS2 2.41–2.44+ through version-adaptive compatibility profiles and a 24-app Web API emulator, empirical evaluation is anchored against a pinned DHIS2 v2.43.3 reference deployment across three clinical workflows."*

#### 2. Section 1.4 Scope & Table 1.1 (pp. 3–4) — Recommended Alignment
- **Key strategic recommendation (Platform Scope vs. Evaluation Scope):** Do **not** delete your tight MSc evaluation boundaries (the 3 workflows, F1–F8 fault scenarios, seeds 101–120, ISO/IEC 25010:2023 metrics)—tight experimental bounds are a *strength* for MSc examiners! Instead, resolve the contradiction between *"analytics/admin excluded"* and the implemented system by adding a crisp two-tier scope distinction:
  > **Platform Engineering Scope vs. Empirical Evaluation Scope:** *"The implemented DER engineering baseline (`v2.3.124`, Android `v0.2.6-alpha`, Agent `v1.4.0-alpha.9`) provides a production-ready facility edge platform including an embedded Admin UI, hybrid hosting for all 24 official DHIS2 core apps, bidirectional pull reconciliation, an on-edge columnar analytics engine, and encrypted WAL/PITR backups. To maintain rigorous experimental control within MSc Plan B constraints, the empirical evaluation in Chapter 3 deliberately scopes benchmarking to three core workflows (aggregate monthly reporting, single-event capture, and multi-stage tracker/workflow handoffs), local validation/program-rule execution, P2P `DPP/1` continuity, and lightweight facility summaries against DHIS2 v2.43.3—excluding full nationwide analytics, clinical decision support (CDS), multi-site active-active replication, and automated HA edge failover from the experimental claims."*
- **Table 1.1 Exact Fixes:**
  - Change `ERRORONCOMPLETE` → `SHOWERRORONCOMPLETE` and optionally add `WARNONCOMPLETION_ON_FIELD`.
  - Fix the wrapped URL `/api/completeDataSetRegistratio\nns` by widening the column or placing a soft break before `/api/`.
  - Note under *Metadata & Aggregate API* that while DER implements full `/api/schemas`, `/api/dataStore`, and `/api/analytics` emulation for DHIS2 core app compatibility, metadata authoring and full analytics benchmarks remain outside the primary evaluation claims.
  - Update the baseline commit reference on p. 3 from `commit cd265e35` to the current frozen release tag/commit (e.g., `a8499a34` or your tagged proposal snapshot).

#### 3. Figure 1.1 (p. 6) — Recommended Diagram Update
Update the client tier of Figure 1.1 so it accurately depicts:
1. **DER Web Client (PWA)** — Desktop/Laptop/Tablet browsers (`DER_ESM` + `DHIS2_IFRAME`, IndexedDB, Service Worker, `DPP/1` WebRTC).
2. **DER Native Android Client (`org.der.android`)** — Android tablets/handhelds (Compose, Room, WorkManager, NSD/mDNS, `DPP/1` WebRTC, on-device rules, QR enrolment).
3. **DER Admin UI (`/admin`)** — Local operator/facility administrator console.
4. **DER Server (Edge Appliance)** — Spring Boot 3.3.8 + PostgreSQL 17 + Coturn STUN/TURN + JmDNS/Avahi + Ed25519 Device CA + Outbox Journal & Inbound Pull.
5. **Central DHIS2 (v2.41–2.44+; v2.43.3 Evaluation Reference)** + optional **DHIS2 Edge Agent** upstream notifier.

#### 4. Section 3.4 System Architecture & Prototype Implementation (pp. 14–17) — Copy-Ready Corrections
Replace the four mismatched passages in §3.4 with the verified architecture below:

- **Technology Stack (p. 14):**
  > *"The DER Server is implemented in **Java 21**, **Spring Boot 3.3.8**, and **PostgreSQL 17** (managed by 143 Flyway SQL migrations), packaged for Linux facility appliances with Nginx reverse proxying, Coturn STUN/TURN, Avahi/JmDNS discovery, AppArmor, nftables, and fail2ban. Clinical endpoints run either the **React 18 / TypeScript 5.6 / Vite 5.4 PWA** (using IndexedDB, custom Service Worker, `@noble/curves` Ed25519 bundle verification, and hybrid `DER_ESM` / `DHIS2_IFRAME` app hosting) or the **16-module Native Android Client** (Kotlin 2.0, Jetpack Compose, Room, WorkManager, native WebRTC, ML Kit QR scanning, and on-device DHIS2 rule evaluation)."*

- **Security, Identity & Device Trust (p. 15):**
  > *"Transport is protected over HTTPS/TLS, paired with an on-edge **Ed25519 Certificate Authority (`der.network_ca`)** that signs per-device enrolment attestations via single-use 30-minute QR/enrolment tokens; `DeviceApprovalInterceptor` gates application access and writes on explicit administrator `APPROVED` trust and single-organisation-unit binding. Authentication is **offline-capable**: credentials mirrored from central DHIS2 are verified locally via **Argon2id** (`m=65536, t=3, p=1`) with constant-time dummy verification and per-IP/per-user rate limiting, issuing **256-bit opaque session tokens** stored as **SHA-256 digests** in `der.edge_session` and delivered via `HttpOnly; SameSite=Strict` `DER_SESSION` cookies (default **4-hour TTL**). Offline access is bounded by configurable first-time-offline policy (`REQUIRE_ONLINE_FIRST` / `BOOTSTRAP_ONLY`), a **30-day offline credential-age window**, a `60 s` clock-drift guard, optional TOTP MFA, and audited host-token break-glass recovery. During edge-server outages, peers mutually verify cached server-signed **PeerAttestations** (device identity, roles, facility OU binding, expiry, and Ed25519 signature) before admitting `DPP/1` frames."*

- **Conflict Detection & Three-Class Merge Protocol (p. 15):**
  > *"Workflow steps enforce `COMPLETES_BEFORE` DAG dependencies across `OPEN`, `AWAITING`, `COMPLETED`, and `REJECTED` run states. Concurrent divergence is governed at two levels: (i) `ConflictDetector` scans workflow contributions across `AGGREGATE_CELL`, `EVENT_DATA_VALUE`, and `TEI_ATTRIBUTE` identities, auto-deduplicating identical writes and blocking compilation on divergent `PENDING_REVIEW` conflicts until resolved manually; and (ii) incoming peer operations carry an optional `DPP/1` `mergeHint` (`logicalKey`, ISO-8601 `clientTimestamp`, optional `prevRevision`, and `numericValue`) dispatched by `MergeDispatcher` (ADR-0042) into one of three declarative per-entity-type classes: **`LWW`** (newer `clientTimestamp` with deterministic UUID tie-break, archiving displaced values in `historic_divergence`), **`COMMUTATIVE`** (automatic numeric summation of aggregate counters with `merge_provenance`), or **`MANUAL`** (default routing to `ConflictReviewService`). Local pre-submission rule checks provide provisional edge validation, while central DHIS2 remains authoritative upon journal settlement."*

- **Outbox Journal, Uncertain Outcomes & Inbound Pull (p. 17):**
  > *"Every write appends an idempotent `UUID` entry to `der.operation_journal` spanning eight entity types (`AGGREGATE_DATA_VALUE`, `EVENT`, `TRACKED_ENTITY`, `ENROLLMENT`, `PROGRAM_STAGE_EVENT`, `RELATIONSHIP`, `ENROLMENT_NOTE`, and `AGGREGATE_DATASET_COMPLETION`) and transitions deterministically across seven states: **`PENDING`**, **`IN_FLIGHT`**, **`CENTRAL_ACCEPTED`**, **`CENTRAL_REJECTED`**, **`RETRYABLE`**, **`UNKNOWN_OUTCOME`**, and **`CONFLICT_REVIEW`**. When WAN drops interrupt transmission, `StuckInFlightReaperService` and `UncertainOutcomeResolver` query central DHIS2 to disambiguate `UNKNOWN_OUTCOME` operations prior to retry. `JournalRetentionService` executes a scheduled daily purge of terminal rows (configurable, default **90 days**). Complementing outbound drain, `DataPullService` performs cursor-tracked incremental pulls (`AggregatePuller`, `EventPuller`, `TrackerPuller`) to reconcile upstream central edits back to the edge."*

#### 5. Evaluation Harness Alignment (§3.5–§3.6, pp. 17–24)
- Confirm in §3.5 that the repository already provides a reproducible evaluation harness under `scripts/evaluation/` (39 scripts), including:
  - `proposal_experiments/run_proposal_evaluation.py` (baseline latency, peer attestation & idempotent ingestion, local analytics, sync policy snapshot),
  - `proposal_experiments/wan_fault_proxy.py` (programmable WAN fault injection),
  - `proposal_experiments/exp3_server_loss_continuity.mjs` (edge-server loss P2P continuity),
  - `chaos.sh`, `chaos_journal_recovery.sh`, `chaos_pull_write_interlock.sh`, `soak_72h.sh`, `forbidden_access_matrix.py`, `nfr08_api_parity.py`, `backup_integrity.py`, and `der_bench.py`.
- Note for Chapter 3 execution: verify that `run_proposal_evaluation.py` login endpoint (`/edge-api/v1/auth/login` vs `/edge-api/v1/auth/sign-in`) is aligned with `SecurityConfig` before running the final seeded F1–F8 experiments! (Audit bonus catch: `SecurityConfig.java` exposes `/edge-api/v1/auth/sign-in`, whereas `run_proposal_evaluation.py` line 45 calls `/edge-api/v1/auth/login`—confirm whether an alias exists or update the script before data collection.)

#### 6. Structural & Editorial Pre-Submission Checklist (Makerere CoCIS Compliance)
- [ ] Delete blank Page 2 between Cover Page and Declaration.
- [ ] Fix justification spacing on Declaration supervisor lines (p. ii) using left-aligned tab stops or borderless table.
- [ ] Update Word Table of Contents (`Right-click → Update Field → Update entire table`) on p. iv to replace the placeholder string with real page numbers.
- [ ] Add **Appendix B (`Table B1: Indicative Project Budget`)** after Appendix A (p. 34), or remove its reference from the List of Tables on p. iv.
- [ ] Fix table column wrapping in Table 1.1 (`/api/completeDataSetRegistrations`) and Table 3.3 (URL spacing).
- [ ] Verify consistent version strings across Cover, Abstract, Chapter 1, Chapter 3, and References (`DER 2.3.124`, `Android 0.2.6-alpha`, `Spring Boot 3.3.8`, `DHIS2 2.41–2.44+` with `v2.43.3` evaluation reference).

---

## 6. Architecture Decision Record (ADR) Lineage Summary

The implemented codebase is backed by **43 Architecture Decision Records** (`docs/architecture/decisions/`), which provide strong traceability and defensible engineering justification for the MSc proposal and defense—most notably:
- **ADR-0004:** Hybrid edge topology & offline-first operation journal.
- **ADR-0005 & ADR-0037:** Dual app hosting (`DHIS2_IFRAME` custom/official apps + Ed25519-signed `DER_ESM` bundles).
- **ADR-0014:** Hardened single-site Linux pilot deployment topology.
- **ADR-0015 & ADR-0019:** Single-organisation-unit device binding & explicit device approval trust gate.
- **ADR-0018, ADR-0022–0026, ADR-0036, ADR-0041:** DAG-structured distributed capture workflows & service-point routing across Web and Android.
- **ADR-0027:** Chain-via-hub inter-facility referrals (`nextHopOrgUnitUid`).
- **ADR-0029:** Central `dhis2-edge-agent` upstream broadcast companion.
- **ADR-0033:** Embedded Admin UI served directly from DER Server (`/admin`).
- **ADR-0038:** `DPP/1` — DER Peer Protocol v1 (workflow-handoff WebRTC mesh).
- **ADR-0042:** Three-class P2P conflict merge protocol (`LWW`, `COMMUTATIVE`, `MANUAL`).
