# DER Client Runtime (PWA)

Vite + React + TypeScript progressive web app. The device-facing shell that CHWs and operators sign into. Runs standalone in any Chromium-based browser (desktop or mobile), inside the Capacitor WebView wrap, or -- functionally equivalently -- alongside the native Android app.

Local dev port `:5174`. Production builds are served by the DER server at `http://<der-host>/client/` (via nginx or a local static host).

---

## Contents

- [Prerequisites](#prerequisites)
- [Commands](#commands)
- [Architecture](#architecture)
- [App dispatch (ADR-0037)](#app-dispatch-adr-0037)
- [Service worker + offline queue](#service-worker--offline-queue)
- [P2P mesh (ADR-0041)](#p2p-mesh-adr-0041)
- [Testing](#testing)
- [Config and env](#config-and-env)

## Prerequisites

| Tool | Version |
|---|---|
| Node.js | 20.x |
| npm | 10.x |

## Commands

```bash
npm install
npm run dev               # Vite dev server on :5174 (proxies /api/* + /edge-api/v1/* to localhost:8085)
npm run build             # Production build -> dist/
npm run build:vendor      # Rebuild pinned vendor chunks under public/vendor/
npm run build:apps        # Bundle every client/apps/<name>/src/index.tsx into <name>/dist/bundle.js
npm run preview           # Serve dist/ on :5174
npm test -- --run         # Vitest unit suite (678 tests)
npm run typecheck         # tsc --noEmit
npm run lint              # ESLint
npm run format:check      # Prettier dry-run
npm run test:e2e          # Playwright
```

## Architecture

```
src/
├── App.tsx                    # Router root; mounts DerShell + routes
├── main.tsx                   # React root + service worker registration
│
├── api/
│   └── edgeApi.ts             # Fetch wrapper (~2 200 lines)
│
├── apps/                      # App-dispatch shell (ADR-0037)
│   ├── AppHost.tsx            # Iframe-free host that mounts signed ESM bundles
│   ├── AppDispatcher.tsx      # Route /apps/<key>/* -> AppHost
│   ├── IframeHost.tsx         # Fallback host for DHIS2 custom apps
│   ├── catalogue.ts           # Installed-app catalogue
│   ├── installer.ts           # Download + verify (Ed25519) + install
│   ├── sdk-bridge.ts          # Shell-side implementation of @der/app-sdk hooks
│   ├── sdk-runtime.ts         # Runtime injected into app bundles
│   └── signatures.ts          # Ed25519 verification via WebCrypto
│
├── auth/
│   └── AuthContext.tsx        # Session + sign-in + token refresh
│
├── components/                # Shared UI primitives (CaptureFormRenderer, SyncStatusPill, ...)
│
├── dbe/                       # Device-backed environment (storage + continuity + prefetch)
│   ├── storage.ts             # Persistent storage (opt-in) + eviction guard
│   ├── continuity.ts          # Session continuity across SW cycles
│   ├── prefetch.ts            # Pre-fetches static assets + metadata snapshots
│   ├── pwaInstall.ts          # Install prompt orchestration
│   └── InstallBlocker.tsx     # Modal: encourages install when persistent-storage denied
│
├── device/                    # Device enrolment + boot
│   ├── DeviceBoot.tsx         # Startup splash + enrol-handshake
│   └── DeviceEnrollment.ts
│
├── env.d.ts                   # __DER_VERSION__ + __DER_APP__ ambient declarations
│
├── forms/                     # Form validation helpers
│
├── hooks/
│   └── useRunValidation.ts    # Validation-rule evaluator hook
│
├── offline/                   # Offline-queue primitives
│   ├── queue.ts               # IndexedDB-backed FIFO queue
│   ├── replay.ts              # Drains queue when reachability returns
│   ├── useOnlineStatus.ts     # Combined navigator.onLine + /edge-api/v1/system/health probe
│   ├── useReachability.ts
│   ├── vault.ts               # Encrypted at-rest storage of pending submissions
│   └── vaultApi.ts            # Vault CRUD against the local SQLite via /edge-api/v1/vault
│
├── orgunit/
│   └── OrgUnitBindingContext.tsx   # Single-OU device binding (ADR-0015)
│
├── p2p/                       # Peer mesh (ADR-0041)
│   ├── mesh.ts                # Mesh membership + heartbeats
│   ├── peerConnection.ts      # WebRTC peer connection + data channels
│   ├── peerProjection.ts      # UI model projection of mesh state
│   ├── peerSignaling.ts       # mDNS / relay signalling
│   ├── journalReplicator.ts   # Operation-journal replication over mesh
│   ├── workflowReplicator.ts  # Workflow state replication over mesh
│   └── derPeerProtocol.ts     # Framing + versioning
│
├── periods/
│   └── periodTypes.ts         # Period UI helpers (shared with admin-ui via common/util)
│
├── pwa/
│   └── manifest.test.ts       # Validates manifest.webmanifest
│
├── screens/                   # Standalone screens (not app-dispatched)
│   ├── SignIn.tsx             # Device sign-in (OU-bound)
│   ├── DerHome.tsx            # Launcher for installed apps + workflows
│   ├── RecentWork.tsx
│   ├── DeviceBoot                           # Enrolment splash
│   ├── signin/                              # Layout variants (hero, marketing, sidebar, standard)
│   ├── Drafts, SubmittedReview, Dhis2Status, DerStorage, DevicePeers, SyncStatus,
│   │  OfflineQueue, NetworkStatus, Help, AboutDer, AccountPreferences, ...
│   └── (AggregateEntry.tsx is legacy -- client/apps/data-entry is the replacement)
│
├── shell/                     # Top-level chrome
│   ├── DerShell.tsx           # Router shell with topbar + nav
│   ├── DerTopbar.tsx          # Logo + user menu + online indicator
│   ├── DerBreadcrumb.tsx
│   ├── UserMenu.tsx
│   └── ForwardToApp.test.tsx
│
├── storage/
│   └── storage.ts             # Typed wrappers over window.localStorage + IndexedDB
│
├── styles.css, styles/{shell.css, tokens.css}
└── test/                      # Vitest setup + renderWithProviders
```

Test helpers at the root: `verify-analytics.mjs`, `verify-dbe-cache.mjs`, `verify-dbe-storage.mjs`, `verify-p2p-dbe-e2e.mjs`, `verify-peers.mjs` -- real Playwright-driven end-to-end checks used during development.

## App dispatch (ADR-0037)

The runtime is a host for **signed ESM app bundles** that live under [`../apps/`](../apps/) (see [`../apps/README.md`](../apps/README.md)). Each app is a single `src/index.tsx` bundled by esbuild into a `dist/bundle.js` with `react`, `react-dom`, `react-router-dom` and `@der/app-sdk` externalised. The shell provides each dependency via `<script type="importmap">` so the app and shell share the same React instance (hooks require this).

Each bundle is signed Ed25519 server-side at upload; the client verifies the signature with WebCrypto before dynamic-importing the Blob URL. The SDK hooks (`useAuth`, `useOrgUnitBinding`, `useOnlineStatus`, `useDevice`, `useDerApi`) are proxied through `__DER_SDK_RUNTIME__` installed by the shell at boot.

Build all apps (from the client runtime so they share node_modules):

```bash
npm run build:apps
```

See [`client/sdk/README.md`](../sdk/README.md) for the contract.

## Service worker + offline queue

- `public/sw.js` -- small, hand-written SW. Scope = `/` of the serving origin. Caches the SPA shell + pinned vendor chunks + critical `/edge-api/v1/*` responses.
- `src/offline/queue.ts` + `vault.ts` -- mutations queue in IndexedDB + an encrypted vault; `replay.ts` drains them when reachability returns.
- `src/dbe/storage.ts` -- requests persistent-storage permission at install; falls back with an in-app banner explaining eviction risk.

## P2P mesh (ADR-0041)

Edge-server-down mode. `src/p2p/*` establishes a mesh of devices via WebRTC data channels, with mDNS or an admin-chosen relay for signalling. The mesh carries:

- Operation-journal entries (`journalReplicator.ts`) -- enables LAN capture when the edge server is offline.
- Workflow state (`workflowReplicator.ts`) -- enables field hand-off between devices.
- Metadata sync (`metadataSyncReplicator.ts`) -- enables metadata refresh via peers when the edge is unreachable.

Framing + versioning is in `derPeerProtocol.ts`.

## Testing

```bash
npm test -- --run        # 678 vitest tests
npm run typecheck        # tsc --noEmit -- zero errors expected
```

E2E lives at `e2e/` (Playwright). The `verify-*.mjs` scripts at the root are developer loops used to debug specific flows (DBE cache, storage, P2P handshake, analytics). They require a running server.

## Config and env

- `__DER_VERSION__` -- injected at build from the root `VERSION` file.
- `__DER_APP__` -- injected into dispatched bundles; identifies the current app context.
- The dev server proxies `/api/*` and `/edge-api/v1/*` to `http://localhost:8085` by default -- change in `vite.config.ts`.

## Pointers

- SDK contract: [`../sdk/README.md`](../sdk/README.md)
- Dispatched apps: [`../apps/README.md`](../apps/README.md)
- Mobile wrappers: [`../mobile/README.md`](../mobile/README.md)
- Device Backed Environment (DBE) spec + continuity: [`docs/architecture/decisions/0030-pwa-device-backed-env.md`](../../docs/architecture/decisions/)
- P2P mesh: [`docs/architecture/decisions/0041-native-android-client.md`](../../docs/architecture/decisions/)
