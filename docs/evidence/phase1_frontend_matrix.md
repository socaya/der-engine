# DER Phase 1 -- Client, Admin UI, Apps & Mobile Matrix

Scope: `admin-ui/`, `client/`, `apps/*`, `android/`, `android-capacitor/`. Target layout from plan section 7.

## 1. admin-ui/ -> `server/admin-ui/`

Disposition: **MOVE** (whole-tree relocation), with **internal SPLIT** of the four oversized screens and the single transport file.

| File | Lines | Disposition | Target |
|---|---:|---|---|
| `src/screens/CapabilityScreens.tsx` | 5 742 | **SPLIT** per domain surface | `src/screens/capability/{identity,network,...}.tsx` |
| `src/screens/EACoreScreens.tsx` | 2 529 | **SPLIT** per domain surface | `src/screens/eacore/{...}.tsx` |
| `src/screens/Network.tsx` | 2 080 | **SPLIT** by section | `src/screens/network/{connectivity,peers,discovery,...}.tsx` |
| `src/screens/shared.tsx` | 2 030 | **SPLIT** by component family | `src/components/{forms,panels,dialogs}/*.tsx` |
| `src/screens/workflow/WorkflowForm.tsx` | 1 388 | **KEEP, review** | `src/screens/workflow/` (verify cohesion, likely acceptable) |
| `src/screens/analytics/DerAnalyticsEngine.tsx` | 1 221 | **KEEP, review** | `src/screens/analytics/` |
| `src/api/edgeApi.ts` | 4 343 | **SPLIT** per domain API module | `src/api/{metadata,data,workflow,sync,devices,applications,security,monitoring,settings}.ts` + `src/api/transport.ts` for auth/error/retry |
| *(remaining 262 files)* | -- | **MOVE** | `server/admin-ui/` wholesale |

Plan section 7 requires:
- Split by metadata / data / workflow / sync / devices / applications / security / monitoring / settings.
- Preserve routes, permissions, offline caches, service-worker scope, asset paths, user-visible behaviour.
- Update workspace paths, package locks, build scripts, CI, Maven asset integration and mobile packaging together.
- Do NOT commit `dist/` output unless an explicit distribution requirement is documented.

**Baseline** (from `phase0_baseline.md`): 1 758 / 1 758 tests green. Any Phase 6 commit must leave this count stable or grow it.

**Invariant to preserve**: the admin-ui's build output is consumed by the Spring Boot jar (`server/`); verify the Maven assembly integration before relocating.

## 2. client/ -> `client/runtime/`

Disposition: **MOVE** (whole-tree), with **internal SPLIT** of `Help.tsx` and clarification of `client/src/apps/` vs `apps/*`.

| File / folder | Lines / files | Disposition | Target |
|---|---:|---|---|
| `src/screens/Help.tsx` | 3 760 | **SPLIT** per topic, dedupe against manual | Topic rail components under `src/screens/help/{...}.tsx`; link to `docs/DER_System_Documentation.md` for anything duplicating the manual |
| `src/dbe/InstallBlocker.tsx` | 589 | **KEEP, review** | `src/dbe/` |
| `src/screens/DerStorage.tsx`, `DevicePeers.tsx`, `AboutDer.tsx` | 388-692 | **KEEP** | `src/screens/` |
| `src/apps/AppHost.tsx` + `src/apps/*` | 427 | **KEEP** | `src/apps/` -- this is the host shell for dispatched `apps/*` bundles; not the apps themselves. Rename to `src/applauncher/` or `src/shell/apps/` to avoid confusion with `client/apps/` under the new layout. |
| `src/components`, `src/auth`, `src/forms`, `src/hooks`, `src/offline`, `src/orgunit`, `src/p2p`, `src/periods`, `src/pwa`, `src/shell`, `src/device`, `src/dbe`, `src/api` | varies | **KEEP**, review each for duplication with `apps/*/src/` | `client/runtime/src/` |

Plan section 7:
- Client runtime owns local storage, connectivity, synchronization, security, metadata, data and workflow coordination.
- Applications own their user-facing features.

**Baseline**: 678 / 678 tests green.

**Service-worker scope** sits in `src/pwa/`; the path change breaks SW scope if URLs change. Phase 2 must verify.

## 3. apps/ -> `client/apps/`

Disposition: **MOVE** per app; `apps/app-sdk/` renames to `client/sdk/` (section 4, section 7).

| Current | Files | Disposition | Target |
|---|---:|---|---|
| `apps/data-entry/` | 3 TS/TSX (1 huge index) | **MOVE + SPLIT** | `client/apps/data-entry/` -- split `src/index.tsx` (7 831 lines) into aggregate form, selection, validation, completion, persistence, UI state (plan section 3). |
| `apps/capture/` | 46 TS/TSX | **MOVE + SPLIT** | `client/apps/capture/` -- split `features/event/EventSheetPage.tsx` (2 925 lines) and `features/tracker/TrackerDetailPage.tsx` (1 944 lines) per plan section 3/section 7. Split `TrackerRelationshipsSection.tsx` (2 040 lines). |
| `apps/workflow-capture/` | 1 TS/TSX | **MOVE** | `client/apps/workflow-capture/` -- only one file today; confirm this is the full scope before moving. |
| `apps/analytics/` | 1 TS/TSX | **MOVE + SPLIT** | `client/apps/analytics/` -- `src/index.tsx` (814 lines) will need internal split once features land. |
| `apps/app-sdk/` | 2 TS/TSX | **MOVE + RENAME** | `client/sdk/` -- the stable application contracts. Update every workspace package that depends on `@der/app-sdk`. |

Plan section 7:
- "Capture should group Event and Tracker features separately with genuinely shared form components."
- "Data Entry should group aggregate selection, forms, validation, completion and data access."
- "SDK owns stable shared application contracts."
- "Avoid duplicated API clients between applications where SDK contracts suffice."

**Follow-up required**: audit duplicate API clients between `client/src/api/`, `admin-ui/src/api/edgeApi.ts` and `apps/*/src/` -- move overlap into SDK.

## 4. android/ -> `client/mobile/android/`

Disposition: **MOVE** (whole-tree), preserving Gradle module layout.

| Gradle module | Target |
|---|---|
| `android/app/` | `client/mobile/android/app/` |
| `android/core/{design,auth,p2p,rules,sync,data,domain,offline}/` | `client/mobile/android/core/{...}/` |
| `android/feature/{settings,capture,dataentry,dashboard,workflow,approvals,devices}/` | `client/mobile/android/feature/{...}/` |
| `android/gradle/`, `settings.gradle.kts`, `build.gradle.kts`, `gradlew*`, `gradle.properties` | `client/mobile/android/` (root of the module) |

Plan section 7 + section 13: mobile builds are reserved for Phase 8 verification. **Baseline NOT RUN** today -- Android SDK not installed.

**Invariants to preserve**:
- Package namespace in `AndroidManifest.xml` (not changed by file move).
- `local.properties` is gitignored -- note the move in README so the developer re-creates it at the new path.
- Signing config / proguard paths relative to the module root.

## 5. android-capacitor/ -> `client/mobile/capacitor/` or **ARCHIVE**

Disposition: **INVESTIGATE** -> likely **MOVE** or **ARCHIVE**.

Current content (4 tracked files):
- `README.md`
- `capacitor.config.ts`
- `package.json`
- `www/` (static shell)

Plan section 4: "assess overlap before retiring either." Questions to answer before Phase 2:

1. Is the Capacitor target currently built by any CI job or release script?
2. Does the Capacitor target reach feature parity with native `android/`, or is it an abandoned exploration?
3. If retained, does it depend on `client/` (then it belongs under `client/mobile/capacitor/`) or is it standalone?

If both targets ship, keep both. If only `android/` ships, archive `android-capacitor/` with a README note referencing the final commit so the exploration is still discoverable.

## 6. Cross-cutting invariants

- **npm workspaces** -- top-level `package.json` lists workspaces. The move of `apps/`, `client/`, `admin-ui/` must update that field in a single commit; `package-lock.json` must be regenerated and committed atomically.
- **Vite config / asset base** -- if the Spring Boot jar continues to serve admin-ui under a prefix (e.g. `/admin-ui/`), `vite.config.ts` and public asset references must retain the same `base`.
- **Service-worker scope** for both admin-ui and client -- SW scope is tied to the URL path at install; the server MVC mapping must keep the same scope URL across the move.
- **Mobile -> server contract** -- Android hits `/api/*` and DER-native `/edge-api/v1/*`. No URL change should accompany the move.
- **CI workflows** -- any `paths:` filter in GitHub Actions that references `admin-ui/**`, `client/**`, `apps/**` must update together with the move.
- **DER app manifests** -- `derAppManifest` in each `apps/<name>/package.json` references `appKey`, `module`, `requiresDerApi`; the module names are domain concepts, not path references, so they survive the move.

## 7. Dispositions still **INVESTIGATE**

1. `android-capacitor/` -- live or archived? (see section 5 above)
2. `apps/workflow-capture/` with a single `index.tsx` -- is this a stub or complete? (`wc -l` + read)
3. `apps/analytics/` with a single `index.tsx` -- same question.
4. Duplicate API clients across `admin-ui/src/api/`, `client/src/api/`, `apps/*/src/` -- enumerate and converge on SDK where justified.
5. `client/src/apps/AppHost.tsx` -- rename to avoid clashing with `client/apps/` (the dispatched app packages). Decide between `src/applauncher/` and `src/shell/apps/`.

## Approval items for this artefact

- [ ] Admin UI relocates to `server/admin-ui/` and the four oversized screens + `edgeApi.ts` split per the table above.
- [ ] Client relocates to `client/runtime/`; `Help.tsx` splits and dedupes against the manual.
- [ ] Apps relocate to `client/apps/*`; `app-sdk` renames to `client/sdk/`; oversized app index files (data-entry, capture, analytics) split per plan section 3.
- [ ] Android moves to `client/mobile/android/` with Gradle structure intact; baseline build added in Phase 8.
- [ ] Android-Capacitor investigation closed before Phase 2 starts moving files.
- [ ] Duplicate API clients audit produced as `phase1_api_clients_overlap.md` before Phase 6.
