# DER Phase 1 -- Resolution of INVESTIGATE Items

Scope: closes the five `INVESTIGATE` rows from `phase1_top_level_matrix.md` and the related `INVESTIGATE` rows elsewhere. All findings measured from the working tree at `6b067015`.

## 1. `analytics-store/` -- runtime, not source -> **IGNORED (confirmed)**

- Contents on disk: `facts/cells/.../segment-*.col[.stats.json]` + `manifests/NNNNNNNNN.json` -- these are Analytics Column Store segments written at runtime (matches the 69-file `server/analytics/column/` package).
- `.gitignore` line 17 already covers `analytics-store/`.
- 0 tracked files, confirmed by `git ls-files analytics-store/` returning empty.
- **Disposition**: no action. Confirm `.gitignore` entry survives any future refactor; nothing to move. Document the runtime path in the Server Administration chapter of the manual.

## 2. `android-capacitor/` -- **LIVE and MOVE** -> `client/mobile/capacitor/`

- README (lines 1-7) explicitly says: *"The Capacitor wrap here stays supported for operators/supervisors using the admin read-mostly surface in a WebView; CHW capture moves to the native app."*
- Compatibility matrix in README confirms C-UI-5 features are shipped.
- No references outside its own README / package.json / capacitor.config.ts.
- **Disposition**: **MOVE** per `phase1_top_level_matrix.md` row 6 -> `client/mobile/capacitor/`. Keep both `android/` (native, primary) and `android-capacitor/` (WebView shell for admin surface).

## 3. `scripts/` -- SPLIT lines resolved

Mechanical inventory and runtime-reference grep (see `scripts/run_all_checks.sh`, `scripts/verify_dhis2_reference.py`, `scripts/test_check_*.py`):

| Subdir | Runtime references found | Disposition | Target |
|---|---|---|---|
| `scripts/check_*.py`, `scripts/test_check_*.py`, `scripts/run_all_checks.sh`, `scripts/verify_dhis2_reference.py` | Used by CI (gate reports) and reference verification | **KEEP** at root | `scripts/` |
| `scripts/evaluation/` | Called directly from `scripts/run_all_checks.sh` (seven `python3 scripts/evaluation/*.py` invocations). Writes to `docs/evaluation/evidence/${PHASE}/${COMMIT}` | **KEEP** at root (co-located with the orchestrator) | `scripts/evaluation/` |
| `scripts/deploy/`, `scripts/install/`, `scripts/release.sh`, `scripts/der-manager.sh` | Operational / release | **MOVE** | `deployment/scripts/` |
| `scripts/dev/` (incl. `restart_der_server.sh`) | Developer loops; referenced by CLAUDE.md memory | **KEEP** at root | `scripts/dev/` (memory entry stays correct) |
| `scripts/smoke/` | Cross-component smoke | **MOVE** | `tests/smoke/` (per `phase1_tests_classification.md` once `tests/` is repopulated) |
| `scripts/seeds/` | Dev-only DB seeds | **KEEP** at root | `scripts/seeds/` |
| `scripts/lint/` | Repo-wide linters | **KEEP** at root | `scripts/lint/` |

**Correction** to `phase1_database_scripts_docs_matrix.md` section 2 (scripts/evaluation disposition): the previous row said *"MOVE -> docs/evidence/evaluation/"*. That is wrong -- `scripts/evaluation/*.py` is **executable code** invoked by `run_all_checks.sh`, not static evidence. It stays under `scripts/evaluation/` (code); the **outputs** it writes to `docs/evaluation/evidence/` stay there (reports).

## 4. `tests/` -- classification resolved

Resolved in `phase1_tests_classification.md`: all 11 tracked files are Markdown NFR specs. **MOVE** them to `docs/specifications/nfr/`. Delete the empty `tests/` tree; re-create when the first cross-component executable scenario lands (plan section 13).

## 5. `DER_Full_System_Documentation/PACKAGE_MANIFEST.json` -- no consumers -> **REMOVE**

- `git grep PACKAGE_MANIFEST` returns zero hits outside these Phase 1 evidence files (which only mention it in prose).
- No CI job, no script, no server code loads it.
- README is a thin wrapper.
- **Disposition**: merge any unique prose into `docs/DER_System_Documentation.md`, then **REMOVE** the `DER_Full_System_Documentation/` directory entirely. Record removal commit for provenance.

## 6. `apps/workflow-capture/` and `apps/analytics/` -- not stubs

Previous matrix noted "single-file apps" and flagged for investigation. Verified:

- `apps/workflow-capture/src/index.tsx`: **441 lines** -- substantive implementation.
- `apps/analytics/src/index.tsx`: **814 lines** -- mixes three transports (`${API}`, `/edge-api/v1/*`, `/api/*`) per `phase1_api_clients_overlap.md` section 1.

Both **MOVE** per `phase1_frontend_matrix.md` section 3 and benefit from the section 5 analytics transport decomposition in Phase 6.

## 7. `web/MetadataP2pSyncController` -- resolution deferred to Phase 2 jdeps

Keep flagged in `phase1_controllers_matrix.md` ambiguous list. Final target chosen after `jdeps` confirms whether its primary edges go to `metadata/` or `sync/p2p/`.

## 8. `web/PeerOperationsController` -- resolution deferred to Phase 3 follow-up

Move the file as-is in Phase 3 (behaviour-preserving) to `network/peer/`. Split the `/auth/peer-attestation` endpoint out in a separately approved Phase 3 follow-up commit if the cross-cutting between NET and SEC is painful.

## 9. `web/WorkflowRunController` vs `web/CaptureWorkflowController` -- route conflict check

Both declare class-level `@RequestMapping("/edge-api/v1/workflows")`. Spring tolerates this iff **method-level** paths don't collide. Phase 2 verifies with `curl`-equivalent or a `@WebMvcTest` slice that both controllers' routes are still registered at app start; if any method-level collision exists, resolve before the Phase 3 move.

## 10. `web/SyncStatusController` route `/edge-api/v1/records` -- mismatch to preserve

Historical URL. Grep confirms clients (admin-ui + client `edgeApi.ts`) call `/edge-api/v1/records`. **Preserve** the URL across the Phase 3 source move; rename Java class only if we are willing to update all consumers in one commit (recommended: defer rename to Phase 6 when the admin-ui API module split lands).

## Approval items for this artefact

- [ ] `android-capacitor/` is a live target and moves to `client/mobile/capacitor/`.
- [ ] `scripts/evaluation/` stays under `scripts/` (code, not evidence); `scripts/{deploy,install,release.sh,der-manager.sh}` move under `deployment/scripts/`; `scripts/smoke/` moves under `tests/smoke/`.
- [ ] `DER_Full_System_Documentation/` is removed after its unique prose merges into `docs/DER_System_Documentation.md`.
- [ ] `tests/` empties entirely (per `phase1_tests_classification.md`); subdirectories are not preserved for symmetry.
- [ ] `analytics-store/` stays gitignored and runtime-only; the manual documents its filesystem path.
- [ ] Ambiguous controllers (`MetadataP2pSyncController`, `PeerOperationsController`, `WorkflowRunController`/`CaptureWorkflowController`, `SyncStatusController`) resolve as described in section 7-section 10 during Phase 2 / Phase 3.
