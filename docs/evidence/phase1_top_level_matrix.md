# DER Phase 1 -- Top-Level Directory Migration Matrix

Scope: the 16 visible root directories of `der-engine`, classified against the target layout in `development/restructuring-plan.md` section 4. Measurements use `git ls-files` (tracked only) at commit `18fc2e48` on branch `refactor/der-engine-structure`.

Disposition legend (per section 3): **KEEP** / **MOVE** / **SPLIT** / **MERGE** / **ARCHIVE** / **REMOVE** / **INVESTIGATE**.

| # | Current root | Tracked files | Disposition | Proposed destination | Rationale / notes |
|---|---|---:|---|---|---|
| 1 | `server/` | 1 032 | **KEEP** | `server/` | Spring Boot module, Maven wrapper, Flyway resources, admin-ui build hooks. Target layout per section 5. **Internal package re-org** is covered by `phase1_server_packages_matrix.md` (separate artefact). |
| 2 | `admin-ui/` | 270 | **MOVE** | `server/admin-ui/` | section 4 explicitly places admin UI under server. Verify Maven assembly paths, `vite.config.*`, CI workflow references and the `derApi` base URL before move. Tests: 1 758 passing today. |
| 3 | `client/` | 239 | **MOVE** | `client/runtime/` | section 4 renames to `runtime`. Workspace root for `apps/*` via `npm workspaces` -- package-lock + npm workspaces config must move together. |
| 4 | `apps/` | 71 | **MOVE** | `client/apps/` | section 4: `apps/<name>` moves wholesale; `apps/app-sdk` renames to `client/sdk/`. Each app is a workspace package of `client/`; move after step #3 so path invariants stay consistent. |
| 5 | `android/` | 164 | **MOVE** | `client/mobile/android/` | Gradle multi-module (app + core/* + feature/*). Move preserves Gradle structure. Build on Android SDK -- **NOT RUN** in Phase 0. |
| 6 | `android-capacitor/` | 4 | **INVESTIGATE** -> likely **MOVE** or **ARCHIVE** | `client/mobile/capacitor/` *or* removed | Only 4 tracked files (README + capacitor.config.ts + package.json + www). Plan section 4 says "assess overlap before retiring either" relative to `android/`. Capture its runtime state and whether it's currently built/distributed before moving. |
| 7 | `agents/` | 4 | **MOVE** | `agent/` | Contains `dhis2-edge-agent/` (pom + src, 0 tests). Plan section 4 uses singular `agent/`. section 5 section 4 note: "agent remains separate only if its independent deployment lifecycle is confirmed" -- confirm deployment story before committing to a separate module. |
| 8 | `database/` | 139 | **SPLIT** | `server/src/main/resources/db/migration/` (Flyway) + `deployment/` (operational SQL, if any) | 137 Flyway migrations + README. section 8: "Never rename, renumber, edit or reorder applied migrations." Mechanical move only; Flyway `location` config must be updated in lockstep. Verify no operational-only SQL is mixed in before the split. |
| 9 | `deployment/` | 25 | **KEEP** (consolidate into) | `deployment/` | Contains `nginx/`, `pilot/`, `postgresql/`, `scripts/`, `systemd/`, `tls/`. Will absorb `packaging/`, operational `scripts/` subset, and any operational SQL from `database/`. |
| 10 | `packaging/` | 6 | **MOVE** | `deployment/packages/` | section 4: `packaging/` -> `deployment/packages/`. Contains `deb/` and `tarball/` builders. |
| 11 | `scripts/` | 72 | **SPLIT** | Mostly `deployment/scripts/`; dev-only scripts stay with owning component | Subdirs: `deploy/`, `install/`, `release.sh`, `der-manager.sh` -> `deployment/scripts/`. `dev/`, `smoke/`, `seeds/`, `evaluation/`, `lint/`, `check_*.py` -> classify individually (likely `scripts/dev/` under owning component or kept at root). Must preserve `scripts/dev/restart_der_server.sh` which is referenced by CLAUDE.md memory. |
| 12 | `tests/` | 11 | **KEEP** | `tests/` | section 4: cross-component tests only. Current subdirs: `compatibility/`, `concurrency/`, `performance/`, `recovery/`, `security/`. Verify each test is actually cross-component before retaining; a component-local test should move next to its owner. |
| 13 | `docs/` | 587 | **CONSOLIDATE** | `docs/` + `docs/figures/` + `docs/specifications/` + `docs/evidence/` | section 9 target: single authoritative `docs/DER_System_Documentation.md`. **~562 markdown files** repo-wide, most under `docs/`. Full disposition goes in `phase1_docs_matrix.md`. |
| 14 | `DER_Full_System_Documentation/` | 2 | **MERGE** then **REMOVE** | Content folded into `docs/DER_System_Documentation.md`; `PACKAGE_MANIFEST.json` either moved to `docs/evidence/` or discarded after verifying no external consumer | section 4: "merge unique content and manifest into docs; remove redundant wrapper after verification". Only 2 tracked files -- thin wrapper. |
| 15 | `analytics-store/` | 0 | **INVESTIGATE** | TBD | Zero tracked files but 388 KB on disk (`facts/`, `manifests/`). Appears to be runtime output, not source. Confirm gitignore coverage and whether it should be gitignored at root or moved to a runtime data dir. If runtime-only, **REMOVE** from the tracked layout and document the runtime path. |
| 16 | `dist/` | 0 | **KEEP ignored** | n/a | Already `.gitignore`-covered (line 2 + `/dist/`). Contains the 2.2.6 `.deb` and portable tarball -- build output, not source. No action needed except verifying `.gitignore` survives the deployment/packages/ consolidation. |
| -- | `node_modules/` | 0 | **KEEP ignored** | n/a | npm workspaces runtime. No action. |

## Cross-cutting invariants (must survive any move)

- **Maven asset integration** -- admin-ui dist is copied into the Spring Boot jar by the server pom. Path renames must update the `maven-resources-plugin` or `maven-antrun-plugin` configuration in lockstep.
- **Flyway `location`** -- if `database/migrations` moves to `server/src/main/resources/db/migration/`, `application.yml` (or Flyway config) must switch from a filesystem to a classpath location and the migration history table must remain compatible (the SQL content and filenames are unchanged, so the CRC32 checksums should match).
- **npm workspaces** -- package.json / package-lock.json / workspace glob (`"workspaces": [...]`) must update together with `apps/*` and `client/` moves. Verify the lockfile does not record any removed workspace path.
- **Android Gradle `settings.gradle.kts`** -- includes module paths. Moving `android/` under `client/mobile/android/` requires relocating `local.properties` too (gitignored) -- document the move in README.
- **CLAUDE.md memory references** -- `scripts/dev/restart_der_server.sh` is called out by name. If the script relocates, update the memory entry.
- **Service-worker scope** -- service worker is served from a specific path; the admin-ui / client move must preserve the scope so cached offline shells don't break on upgrade.
- **CI / `.github/workflows/`** -- path references, cache paths and artefact uploads must be updated with every move. Inspect before each Phase 2 commit.

## Dispositions still **INVESTIGATE** (resolve before Phase 2)

1. `analytics-store/` -- runtime or source? If runtime, gitignore + remove tracked `.gitkeep`-equivalents; if source, where does it live post-move?
2. `android-capacitor/` -- still a live target or archived in favour of native `android/`?
3. `scripts/` -- produce a line-by-line SPLIT list; some scripts are developer utilities (seeds, lint), some are release/deploy (deploy/, release.sh), and `scripts/evaluation/` may be research artefacts belonging to `docs/evidence/` or `tests/`.
4. `tests/` -- classify each of the 11 tracked files cross-component vs component-local.
5. `DER_Full_System_Documentation/PACKAGE_MANIFEST.json` -- identify consumers (is it referenced by `scripts/check_structure.py` or any CI job?) before discarding.

## Approval items for this artefact

- [ ] Top-level dispositions above are accepted as the target layout for Phase 2.
- [ ] The five INVESTIGATE items will be resolved via follow-up evidence files before any file is moved.
- [ ] Proceed with the **server package** matrix next (`phase1_server_packages_matrix.md`).
