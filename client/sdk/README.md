# `@der/app-sdk`

The public contract every DER-dispatched app imports from. Ships only type declarations and design tokens; the runtime that implements the hooks lives in the client shell, injected via `__DER_SDK_RUNTIME__` at boot.

```ts
import {
  useAuth,
  useOrgUnitBinding,
  useOnlineStatus,
  useDevice,
  useDerApi,
  useVault,
  useStorage,
  ScreenCard,
  StatusPill,
  type DerApi,
} from '@der/app-sdk';
```

---

## Why an SDK

DER-dispatched apps (see [`../apps/`](../apps/)) are **signed ESM bundles** that run inside the client shell (`client/runtime`). The shell provides:
- A single React instance (hooks require this).
- The auth session + cookie.
- The offline-queue + reachability status.
- The org-unit binding (single-OU per ADR-0015).
- The DER edge-API client with offline-safe retries.
- Shell-styled primitives (`ScreenCard`, `StatusPill`) so apps feel native.

The SDK is the **only sanctioned contract** between apps and the shell. Apps that bypass it (raw `fetch`, their own React instance, direct `document.cookie`) will not pass signing-time static checks and will not get help from the shell during offline / mesh / reconnect scenarios.

## Prerequisites

| Tool | Version |
|---|---|
| Node.js | 20.x |

The SDK itself has no runtime dependencies. Its peer-deps (React 18, React DOM 18) are supplied by the shell at runtime.

## Contract (types)

```ts
export interface DerAuth {
  readonly username: string;
  readonly displayName: string;
  readonly roles: readonly string[];       // 'der.sync.read', etc.
}

export interface DerOrgUnit {
  readonly orgUnitUid: string;
  readonly orgUnitPath: string;            // 'Uganda / Kampala / Mulago HC-III'
  readonly bound: boolean;
}

export interface DerApi {
  readonly submitAggregate: (input: unknown) => Promise<unknown>;
  readonly listDrafts: () => Promise<unknown>;
  readonly listEvents: (program: string, pageSize?: number) => Promise<unknown>;
  // Growing per phase1_api_clients_overlap.md section 5 as apps need more
}

export interface DerOnline {
  readonly isOnline: boolean;
  readonly queuedCount: number;
}

export interface DerDevice {
  readonly deviceId: string | null;        // null until enrol lands
  readonly status: string | null;          // PENDING / APPROVED / RETIRED
}
```

## Hooks

```ts
useAuth(): DerAuth                         // signed-in user
useOrgUnitBinding(): DerOrgUnit            // single-OU binding
useOnlineStatus(): DerOnline               // WAN + edge reachability
useDevice(): DerDevice                     // this device's mesh identity
useDerApi(): DerApi                        // offline-safe edge-API client
useVault(): /* encrypted at-rest storage */
useStorage(): /* IndexedDB wrapper */
```

Every hook throws if called outside the shell.

## Components

```ts
ScreenCard({ title?, actions?, children, dataTest? })
StatusPill({ tone: 'success'|'warning'|'danger'|'info'|'neutral', children, dataTest? })
```

## How to build a DER-dispatched app

1. **Scaffold the app** under `client/apps/<your-app>/`:
   ```
   client/apps/<your-app>/
   ├── package.json        # declare derAppManifest (see below)
   ├── src/index.tsx       # default-export a React component
   └── icon.svg            # optional launcher icon
   ```

2. **Declare the manifest** in `package.json`:
   ```json
   {
     "derAppManifest": {
       "appKey": "my-app",
       "displayName": "My App",
       "module": "Capture",
       "version": "0.1.0",
       "requiresDerApi": "1.0.0"
     }
   }
   ```

3. **Mark SDK + React as externals**. There is a Vite config template at [`vite.config.template.ts`](vite.config.template.ts); the globally orchestrated build at [`../runtime/scripts/build-apps.mjs`](../runtime/scripts/build-apps.mjs) already does this (esbuild). Externals:
   - `react`
   - `react-dom`
   - `react-router-dom`
   - `@der/app-sdk`

4. **Build** from the runtime so all apps share one node_modules:
   ```bash
   cd client/runtime
   npm run build:apps
   ```

   Output: `client/apps/<your-app>/dist/bundle.js` -- a single ESM module with a default-exported React component.

5. **Upload** via the admin UI (`Admin UI -> Settings -> App catalogue`). The server signs the bundle with Ed25519 before storing (`management/applications/AppSigningKeyService`).

6. **Install on a device**. The shell's `AppDispatcher` sees the new version in the catalogue, downloads the bundle, verifies the signature with WebCrypto, caches it in IndexedDB, then dynamic-imports its Blob URL and mounts `module.default`.

## Design tokens

`src/tokens.css` is the single source of truth for every colour, radius, type-scale, shadow and motion token used across DER:

- `server/admin-ui/src/styles.css`
- `client/runtime/src/styles/tokens.css`
- `client/apps/*/src/`

A palette change here propagates everywhere on next build. No per-surface overrides.

## Testing

The SDK is types-only; it has no runtime tests of its own. Consumers (apps + shell) test against the contract.

## Pointers

- Apps that use the SDK: [`../apps/README.md`](../apps/README.md)
- Client runtime (the shell that implements the hooks): [`../runtime/README.md`](../runtime/README.md)
- App catalogue + signing: `server/src/main/java/ug/ac/mak/der/management/applications/`
- Migration status + follow-ups: [`docs/evidence/phase1_api_clients_overlap.md`](../../docs/evidence/phase1_api_clients_overlap.md)
- ADR-0037 (device-dispatched apps): [`docs/architecture/decisions/0037-device-dispatched-apps.md`](../../docs/architecture/decisions/)
