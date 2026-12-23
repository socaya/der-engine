# DER Phase 1 -- API Clients Overlap Audit

Scope: the TypeScript/React clients that call the DER edge API. Plan section 7 directive: *"Avoid duplicated API clients between applications where SDK contracts suffice."*

## 1. Inventory

| Location | File | Lines | Exports | Transport |
|---|---|---:|---:|---|
| `admin-ui/src/api/` | `edgeApi.ts` | 4 343 | 511 exported symbols (consts / fns / types / interfaces) | `fetch` wrapper, cookie auth, admin-ui scope |
| `client/src/api/` | `edgeApi.ts` | 2 198 | 153 exported symbols | `fetch` wrapper, cookie auth, client scope |
| `apps/app-sdk/` | `src/index.ts` | 101 | `DerApi` contract: `submitAggregate · listDrafts · listEvents` (3 methods) + hooks (`useAuth · useOrgUnitBinding · useOnlineStatus · useDevice · useDerApi`) | **Contract only** -- runtime is injected by the client shell. |
| `apps/capture/` | `src/features/tracker/DomainCompositeActions.tsx` | -- | n/a | **3 raw `fetch('/edge-api/v1/domain/composite*')`** calls, bypasses SDK |
| `apps/analytics/` | `src/index.tsx` | 814 | n/a | Raw `fetch(\`${API}/*\`)` (unknown base), `fetch('/edge-api/v1/capture/datasets/.../form')`, and DHIS2 `fetch('/api/dataSets?...')` -- three different transports in one file |
| `apps/data-entry/` | `src/index.tsx` | 7 831 | n/a | **SDK-only** -- imports from `@der/app-sdk`; raw `fetch` count = 0 |
| `apps/workflow-capture/` | -- | -- | n/a | Single-file app; not inspected in Phase 1 (stub-sized). |

## 2. Overlap between admin-ui and client `edgeApi.ts`

Mechanical name intersection on top-level `export const/function/async function NAME`:

**20 overlapping function/const names**:

```
deleteDraft                 listRelationshipTypes      runValidation
dhis                        listTrackerEvents          saveDraft
getOrgUnitBinding           metadataList               session
health                      networkAccessPoint         signIn
listDevices                 networkStatus              signOut
listDrafts                  readAggregateValues        submitAggregate
listEvents                  recentActivity
```

These are duplicated implementations across two files in two packages. Each overlap is a divergence hazard -- a bug fix on one side need not reach the other. At least four of the twenty (`submitAggregate`, `listDrafts`, `listEvents`, the `session`/`signIn`/`signOut` auth triplet) are precisely the contracts the SDK was built to deliver to apps.

## 3. Current reality vs plan section 7

| Plan section 7 expectation | Reality today |
|---|---|
| Client runtime owns metadata/data/workflow coordination; apps use SDK. | ✅ `apps/data-entry` uses only `@der/app-sdk`. |
| Applications do not duplicate API clients. | [REMOVED] `apps/capture/.../DomainCompositeActions.tsx` and `apps/analytics/src/index.tsx` call `fetch` directly against `/edge-api/v1/*` and `/api/*`. |
| Shared HTTP transport handles auth, error handling, request config. | ⚠️ `admin-ui/edgeApi.ts` and `client/edgeApi.ts` each implement their own transport; the SDK `useDerApi()` has only 3 methods, so apps fall back to raw fetch when they need anything else. |
| Domain API functions live near their feature. | [REMOVED] 511 exports in a single 4 343-line file in admin-ui. |

## 4. Target shape

```
client/
  sdk/                           # was apps/app-sdk/
    src/
      index.ts                   # hooks + types (unchanged public shape)
      api/
        transport.ts             # auth-aware fetch, error envelope, retry
        metadata.ts              # listMetadata, listRelationshipTypes, ...
        aggregate.ts             # submitAggregate, readAggregateValues, ...
        tracker.ts               # listTrackerEvents, listEvents, ...
        workflow.ts              # runValidation, drafts, ...
        sync.ts                  # health, session, signIn, signOut, ...
        devices.ts               # listDevices, networkStatus, ...
  runtime/
    src/
      api/                       # ONLY client-runtime-specific calls
                                 # (anything an app cannot or should not
                                 #  call directly -- e.g. offline queue
                                 #  introspection, SW scope control).
                                 # All overlapping functions re-export
                                 # the SDK implementation.
server/
  admin-ui/
    src/
      api/
        transport.ts             # admin-ui-specific transport (admin
                                 # cookie scope, CSRF, etc.)
        metadata.ts              # admin-only metadata CRUD + the
                                 # 491 admin-specific exports
        ...                        # one file per domain
```

## 5. Migration plan (Phase 6 -- behaviour-preserving)

1. **Create `client/sdk/src/api/*`** that packages the 20 overlapping functions as the single canonical implementation. Shared transport goes in `client/sdk/src/api/transport.ts` (auth-aware fetch, retry, error envelope).
2. **`client/runtime/src/api/edgeApi.ts` -> 20 re-exports**: each overlapping function re-exports the SDK copy; the remaining 133 client-runtime-specific exports stay. No public behaviour change.
3. **`server/admin-ui/src/api/` splits into domain modules per `phase1_frontend_matrix.md` section 1**. Admin-only functions stay in admin-ui; the 20 overlapping ones re-export from the SDK or call it directly.
4. **`apps/capture/.../DomainCompositeActions.tsx`** -- extend `DerApi` with `listCompositeKinds`, `listComposites(anchorEventUid)`, `submitComposite(payload)`; replace the raw fetches. Verify in the admin-ui audit trail test that existing E2E still passes.
5. **`apps/analytics/src/index.tsx`** -- three transports in one file is a Phase 6 decomposition target in its own right. Separate:
   - `${API}` calls -> `DerApi.analytics.*` (new SDK surface).
   - `/edge-api/v1/capture/datasets/.../form` -> either `DerApi.capture.form()` or inline if app-only.
   - `/api/dataSets?...` DHIS2 emulator call -> `DerApi.dhis2.dataSets()` or document as intentional DHIS2-compat shortcut.
6. **No change to `apps/data-entry/src/index.tsx`** -- already SDK-only; it benefits for free when SDK grows.

Each step is a self-contained PR. Steps 1-3 are mechanical; step 4 adds three SDK methods; step 5 is the most substantive and best handled after apps/analytics is decomposed per `phase1_frontend_matrix.md` section 3.

## 6. Risks

| Risk | Mitigation |
|---|---|
| SDK surface grows beyond "stable contracts" and becomes the new god-file. | section 7: "SDK owns stable shared application contracts" -- gate additions on *multiple* app users. |
| Admin-ui-only endpoints leak into SDK (admin cookie scope, CSRF) and crash on an app client. | Keep the admin-ui transport module separate from the SDK transport; mark admin-only functions by package, not by filename. |
| Breaking behaviour differences between the two current `edgeApi.ts` implementations. | Phase 6 commit sequence starts with a diff of the 20 overlapping functions; any divergence must be resolved explicitly before the re-export lands. |
| Apps compiled against an older SDK break when a new method is added. | `requiresDerApi` in each `apps/<name>/package.json` already pins the minimum SDK major; the installer checks it. |

## 7. Approval items for this artefact

- [ ] The 20 overlapping admin-ui ↔ client edgeApi functions converge in `client/sdk/`.
- [ ] Phase 6 begins with a diff of the 20 overlapping function bodies; divergences are reconciled before the SDK re-export is wired.
- [ ] `apps/capture/.../DomainCompositeActions.tsx` and `apps/analytics/src/index.tsx` stop calling `fetch` directly and route through the SDK.
- [ ] `apps/data-entry/src/index.tsx` remains SDK-only (no regression).
