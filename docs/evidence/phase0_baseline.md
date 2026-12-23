# DER Phase 0 -- Baseline Evidence

Captured on branch `refactor/der-engine-structure` immediately after branch creation. Scope per `development/restructuring-plan.md` section 2, section 3 and section 12 Phase 0 exit gate.

## 1. Repository state

| Item | Value |
|---|---|
| Baseline commit (main HEAD) | `eb777feb42d3ab44a85455f23903b3a61521e9d4` |
| Baseline tag | `pre-restructure-baseline` -> `eb777feb` |
| Refactor branch | `refactor/der-engine-structure` (local; not pushed) |
| Recorded at | 2026-12-22 |
| Captured by | socaya (sole author per `CLAUDE.md` memory) |

The baseline tag is intentionally not pushed yet. section 2 requires *explicit* approval to publish. Current main already contains the Gap #1-#9 engine completions merged as PR #1.

## 2. Toolchain

| Tool | Version |
|---|---|
| OpenJDK | 21.0.10 (Homebrew) |
| Apache Maven | 3.9.9 (via `./mvnw` wrapper in `server/`) |
| Node.js | v20.19.6 |
| npm | 10.8.2 |
| bun | not installed |
| DHIS2 reference pin | 2.44-SNAPSHOT (per CLAUDE.md memory `project_local_dhis2_env.md`) |
| Postgres | 17 (local dev, per CLAUDE.md memory) |

No bun means any planned bun build/test is **NOT RUN** per section 13 ("If dependency downloads or platform tools block tests, report NOT RUN rather than PASS"). Investigate whether any workflow requires it before Phase 1.

## 3. Inventory snapshot

Measured via `git ls-files`; tracked content only.

| Metric | Value |
|---|---:|
| Tracked files | 2 632 |
| Java source files | 915 |
| Markdown files | 562 |
| TypeScript/TSX files | 474 |
| Flyway migrations (`V*.sql`) | 137 |
| Visible top-level dirs | `DER_Full_System_Documentation`, `admin-ui`, `agents`, `analytics-store`, `android`, `android-capacitor`, `apps`, `client`, `database`, `deployment`, `dist`, `docs`, `packaging`, `scripts`, `server`, `tests` (16) |

Hotspots called out in plan section 3 are **unverified at this point** -- their sizes will be confirmed by the Phase 1 inventory. The plan's 2 632 tracked-files figure replaces the earlier approximate 3 161 entries (which included untracked content).

## 4. Build and test baseline

All commands run from each component's directory with the toolchain above. Commits unchanged during capture.

| Component | Command | Tests run | Failures | Skipped | Result |
|---|---|---:|---:|---:|---|
| server | `./mvnw test` | 2 925 | 0 | 0 | PASS |
| admin-ui | `npm run typecheck` | n/a | 0 | n/a | PASS |
| admin-ui | `npm test -- --run` | 1 758 (97 files) | 0 | 0 | PASS |
| client | `npm run typecheck` | n/a | 0 | n/a | PASS |
| client | `npm test -- --run` | 678 (62 files) | 0 | 0 | PASS |
| agents/dhis2-edge-agent | `mvn test` | 0 (no tests present) | 0 | 0 | BUILD SUCCESS, no tests |

**Totals (test-bearing components): 5 361 unit/component tests passing, 0 failing, 0 skipped.**

Not yet executed (reserved for later phases per section 13):

- `npm run build` for admin-ui / client (bundle output)
- `npm run test:e2e` (requires Playwright install)
- Android / Capacitor builds (require Android SDK)
- Server integration tests against a real Postgres (currently uses in-memory / embedded harnesses only)
- Packaging (`deployment/`) -- scripts not yet classified
- Fresh-install and upgrade Flyway runs on a disposable database

## 5. Flyway state

Highest numbered migrations (preserved intact per section 8 "never rename, renumber, edit or reorder"):

```
V133__controlled_sync_defaults.sql                620310e3f70183f9bdf672c0a37c0503fdfc202d3e5831b6faa47c28727248a4
V134__operation_provenance_and_idempotency.sql    24cebcc860bc9d087faf22c6b98273a03a83303fd20b3e1540e531215b75b75a
V135__workflow_run_blocking_reason.sql            49b6466ea478c076c2454d430fc915e5f63bc18f32f400baa9be9612b996419a
V136__program_rule_created_event.sql              2043a98f60a21d21dde3e42f8b8ae3456c27ce679bf0f4c8df4177b8b2e594f6
V137__tracker_async_jobs_persistent_queue.sql     636f2ec6f756aafe13ff71a495af93fc1104e3d62950b380928be7d650f1dee4
```

SHA-256 (content, not Flyway's CRC32 checksum). Treat the full file inventory as a durable contract for Phase 2+.

## 6. Open known limitations recorded here (not fixed in Phase 0)

- Documentation volume (562 Markdown files) is a Phase 7 reconciliation target; evidence of duplication / contradiction has not yet been produced.
- Multiple frontend packages (`admin-ui`, `client`, `apps/*`) lack a single-source transport; evidence lives in section 7 of the plan.
- The `agents/dhis2-edge-agent` module has no unit tests.
- `dist/` and `node_modules/` are top-level and tracked under certain paths; classification pending (section 7 "Do not commit generated dist output unless an explicit distribution requirement is documented").

## 7. Phase 0 exit gate -- checklist

- [x] Baseline commit and tag recorded (section 2 commands executed)
- [x] Refactor branch created from main HEAD (`refactor/der-engine-structure`)
- [x] Clean working tree at tag creation (plan itself the only untracked file; committed on branch)
- [x] Toolchain versions recorded
- [x] Server, admin-ui, client builds/tests executed and recorded
- [x] Agent build executed and recorded
- [x] Flyway migration tail documented
- [x] NOT-RUN items explicitly listed (section 4 table)
- [ ] **Approval to push baseline tag + refactor branch to origin** -- pending
- [ ] **Approval to proceed to Phase 1** -- pending

Phase 1 begins full source/docs inventory + dependency graph + migration matrix. No source moves occur until Phase 2 after the migration matrix is approved.
