# DER Phase 1 -- Database, Scripts, Deployment & Documentation Matrix

Scope: the rest of the repository root not covered by the server-package and frontend matrices. Target layout from `development/restructuring-plan.md` section 4, section 8, section 9.

## 1. database/ -- Flyway migrations and local SQL

Current state:

- `database/README.md` -- authoritative README.
- `database/migrations/` -- 137 `V###__*.sql` files + the migrations README.
- **Flyway is already configured for `classpath:db/migration`** (`server/src/main/resources/application.yml:25`).
- **The build already copies** `database/migrations/*` -> `server/target/classes/db/migration/` via `server/pom.xml:172-180`:
  ```xml
  <directory>${project.basedir}/../database/migrations</directory>
  <targetPath>db/migration</targetPath>
  ```

Disposition: **MOVE** (whole-tree) to `server/src/main/resources/db/migration/`. Delete the `maven-resources-plugin` copy step from `server/pom.xml`.

**Why this is safe**:

- Plan section 8: "Keep server-owned Flyway migrations in their configured resource path." The configured path is already `classpath:db/migration`; the authoritative source currently sits outside the Maven source tree only because of a copy step that predates the current layout.
- The migration files themselves (content, filenames, checksums) do not change -- just their location on disk. Flyway's history table CRC32 is computed from file content; it stays valid.
- section 8: "Never rename, renumber, edit or reorder applied migrations" -- **none** of these happen in this move.

**Preconditions before Phase 2 commits the move**:

1. Snapshot the Flyway checksum of every V###__ against a running DER baseline (not just file SHA-256 -- Flyway uses a specific CRC32 over normalised content).
2. Run `./mvnw spring-boot:run` against a copy of a real DER database before and after the move; confirm "already migrated" (not "pending").
3. Run `./mvnw spring-boot:run` against a fresh database before and after; confirm all 137 migrations apply with identical state.

**Database README disposition**: `database/README.md` + `database/migrations/README.md` merge into the Database chapter of `docs/DER_System_Documentation.md`.

## 2. scripts/ -- 72 tracked files, mixed ownership

Inventory:

```
scripts/
├── check_registers.py                     # Doc consistency check
├── check_structure.py                     # Doc consistency check
├── check_version_consistency.py           # Build-time check
├── test_check_*.py                        # Unit tests for the checkers
├── verify_dhis2_reference.py              # Verifies the pinned DHIS2 reference
├── der-manager.sh                         # Operational CLI
├── release.sh                             # Release helper
├── run_all_checks.sh                      # Aggregator
├── deploy/                                # Deployment utilities
├── dev/                                   # Developer utilities (restart_der_server.sh, etc.)
├── evaluation/                            # Research evaluation artefacts
├── install/                               # Install-time helpers
├── lint/                                  # Lint helpers
├── seeds/                                 # DB seed data for local dev
└── smoke/                                 # Smoke tests
```

Per section 4 / section 8 / section 11, the split:

| Current path | Disposition | Target |
|---|---|---|
| `scripts/deploy/`, `scripts/install/`, `scripts/release.sh`, `scripts/der-manager.sh` | **MOVE** | `deployment/scripts/` |
| `scripts/dev/*` (including `restart_der_server.sh`) | **KEEP** at root | `scripts/dev/` -- referenced by CLAUDE.md memory; path change requires memory update |
| `scripts/smoke/` | **MOVE** | `tests/smoke/` |
| `scripts/seeds/` | **KEEP** / **MOVE** | `scripts/seeds/` -- developer convenience; keep if small, move to `deployment/seeds/` if used by install |
| `scripts/lint/` | **KEEP** or **DISTRIBUTE** | `scripts/lint/` or move specific linters next to the owning component |
| `scripts/evaluation/` | **MOVE** | `docs/evidence/evaluation/` -- research artefact (plan section 13 reproducibility) |
| `scripts/check_*.py`, `scripts/test_check_*.py`, `scripts/run_all_checks.sh`, `scripts/verify_dhis2_reference.py` | **KEEP** at root | `scripts/` -- repo-wide checkers; CI invokes these |

**Follow-up required**: enumerate every `scripts/*.sh` / `.py` reference across CI, Makefile (if any), README, docs, systemd units, Docker files. A grep for each filename must be clean before any move.

## 3. deployment/ + packaging/

Current `deployment/`:
- `deployment/nginx/`
- `deployment/pilot/`
- `deployment/postgresql/`
- `deployment/scripts/`
- `deployment/systemd/`
- `deployment/tls/`

Current `packaging/`:
- `packaging/deb/`
- `packaging/tarball/`

Disposition:

| Source | Disposition | Target |
|---|---|---|
| `deployment/` subtree | **KEEP** | `deployment/` |
| `packaging/deb/`, `packaging/tarball/` | **MOVE** | `deployment/packages/deb/`, `deployment/packages/tarball/` |

Section section 4 explicit mapping: `packaging -> deployment/packages`.

**Invariants**:
- systemd unit files reference absolute install paths + env var names -- move must not change these without a separately approved migration path.
- `.deb` builder scripts reference output paths; audit before Phase 2.

## 4. tests/ -- cross-component tests

Current tracked files (11):
- `tests/README.md`
- `tests/compatibility/`
- `tests/concurrency/`
- `tests/performance/`
- `tests/recovery/`
- `tests/security/`

Disposition: **KEEP** per section 4. Classify each file inside the five subdirectories as cross-component vs component-local; component-local tests move next to their owning module. Produce `phase1_tests_classification.md` once Phase 2 starts.

`scripts/smoke/` (row 2) moves here.

## 5. docs/ -- the big consolidation (562 MD files repo-wide)

Current `docs/` subtree sizing (from `git ls-files`):

| Subdirectory | Files | Notes |
|---|---:|---|
| `docs/releases/` | 328 | **The dominant group.** Per-release notes. Plan section 9 says git history is not a substitute, but 328 files is excessive. **ARCHIVE** older notes into `docs/releases/archive/` by year; keep only the current major cycle in the manual. |
| `docs/ui/` | 67 | Screen register + per-screen specs (per CLAUDE.md memory `project_docs_authoritative.md`). **KEEP** as authoritative supporting material for the manual; link from the UI chapter. |
| `docs/architecture/` | 47 (42 ADRs under `decisions/`) | **KEEP** ADRs as historical records; roll active decisions into the Architecture chapter. |
| `docs/figures/` | 28 | Figures and screenshots. **MOVE** to `docs/figures/`. |
| `docs/pilot/` | 16 | Research artefact (General Hospital metadata) -- **MOVE** to `docs/evidence/pilot/`. |
| `docs/apps/` | 15 | Per-app specs. **MOVE** to `docs/specifications/apps/` or fold into client chapter. |
| `docs/evaluation/` | 12 | Research evaluation. **MOVE** to `docs/evidence/evaluation/` (merges with `scripts/evaluation/`). |
| `docs/requirements/` | 11 | FR/NFR + traceability. **KEEP** as authoritative specification; link from the Requirements chapter. |
| `docs/operations/` | 8 | **MERGE** into Admin/Deployment chapter. |
| `docs/verification/` | 8 | **MERGE** into Testing chapter + evidence subfolder. |
| `docs/project/` | 7 | Repo-process notes. **KEEP** or **ARCHIVE** per content. |
| `docs/interfaces/` | 4 | API docs. **MERGE** into API Contracts chapter or move to `docs/specifications/` as OpenAPI/machine-readable sources. |
| `docs/analytics/`, `docs/hardware/`, `docs/security/`, `docs/site/` | 4 each | **MERGE** into the corresponding chapter. |
| `docs/delivery/`, `docs/proposal/` | 3 each | **MERGE** into Research Methodology chapter or archive. |
| `docs/status/`, `docs/compat/`, `docs/roadmap/` | 1-2 | **MERGE** into the manual; probably obsolete status files. |
| *root `docs/*.md`* | 8 | See below. |

Root `docs/*.md` (8 files):

- `docs/README.md` -> stays as a thin index.
- `development/restructuring-plan.md` -> **KEEP** as implementation record (section 16).
- `development/admin-ui-ux-audit.md` -> fold into `docs/DER_System_Documentation.md` UI chapter; keep as audit artefact under `docs/evidence/audits/`.
- `docs/DER_Admin_UI_Simplification_Enhancement_Plan.md` -> superseded by the completed Phase A + B UI work; **ARCHIVE** under `docs/evidence/audits/`.
- `development/engine-gaps-plan.md` -> **KEEP** as engine-gap plan; gaps were implemented in PR #1. Consider folding into traceability matrix and archiving the plan.
- `docs/dhis2-apps-req.md` -> **MERGE** into Integration chapter.
- `docs/implementation_status.md` -> **VERIFY vs source** (plan section 3 warns status docs are inconsistent); likely **REMOVE** and replace with generated traceability.
- `docs/next-fixes.md` -> **REMOVE** after confirming nothing is unaddressed (git grep for referrers).

Root-level README duplicates (not under `docs/`):

- `README.md`, `CHANGELOG.md`, `CONTRIBUTING.md` -> **KEEP** at root (plan section 9: root README is a concise introduction + quick start).
- Per-subtree `README.md` (admin-ui, client, apps/*, android, database, deployment, ...) -> **KEEP** small (<= 1 screen) and link to the manual. Verify none duplicates the manual verbatim.
- `DER_Full_System_Documentation/README.md` + `PACKAGE_MANIFEST.json` -> **MERGE** into `docs/DER_System_Documentation.md`; **REMOVE** the wrapper directory (section 4 explicit).

## 6. Target `docs/DER_System_Documentation.md` outline

Per section 9, the single manual has 22 chapters. Each chapter needs:
- A content inventory source (which existing files feed it).
- A verification owner (source code, API definition, migration list, test evidence).

| Chapter | Primary source files | Verification |
|---|---|---|
| 1. Introduction / research scope | `docs/README.md`, root `README.md`, `docs/proposal/` | Author statement |
| 2. FR / NFR | `docs/requirements/` | Traceability matrix |
| 3. Architecture + topology + decisions | `docs/architecture/` + ADRs | Repository map |
| 4. Repo map + feature -> source index | **This phase 1 matrix set** | Manual review |
| 5. Metadata | `server/metadata/*` + relevant specs | Source |
| 6. Aggregate / Event / Tracker data | Post-refactor `data/*` | Tests + endpoints |
| 7. Validation + program rules | `rules/` -> `validation/` | Tests (gaps #7-#9) |
| 8. Workflow | `workflow/` + `workflows/*` merge | Tests |
| 9. Sync + conflict + reconciliation | `sync/` + `workflows/journal`, `pull`, `backup` | Journal schema |
| 10. DHIS2 integration | `dhis2/` + `dhis2emulator/` -> `integration/dhis2/` | Compat matrix |
| 11. Network / P2P scenarios | `network/` | Scenarios in `tests/` |
| 12. Security | `security/` | Audit controls |
| 13. Analytics | `analytics/` | Engine tests |
| 14. Server administration | `apps/`, `scheduler/`, `fleet/`, `device/`, ... -> `management/` | UI + API |
| 15. Client runtime / apps / SDK / mobile | `client/`, `apps/`, `android/` | Builds + tests |
| 16. Database + ERD + migrations | `database/migrations/` | Flyway checksum |
| 17. API contracts + examples | `docs/interfaces/` + emulator controllers | OpenAPI |
| 18. Build / install / config / deploy | `deployment/`, `packaging/`, `scripts/` | Runbook |
| 19. Developer guide | **This phase 1 matrix set** + section 11 of plan | Review |
| 20. Testing + research methodology | `tests/`, `docs/evaluation/`, `docs/verification/` | Reproducibility script |
| 21. Troubleshooting + recovery | `docs/operations/` + section 11 manual debugging procedure | Verified commands |
| 22. Traceability + known limitations + release evidence | `docs/releases/` + traceability matrix | Final checklist |

## 7. Approval items for this artefact

- [ ] `database/migrations/` moves to `server/src/main/resources/db/migration/`; the `maven-resources-plugin` copy step is removed; both fresh-install and upgrade are verified against a disposable Postgres before merge.
- [ ] `scripts/` split per the section 2 table.
- [ ] `packaging/*` folds into `deployment/packages/*`.
- [ ] `tests/` stays at root for cross-component tests; classification file produced before Phase 2 for cross-component vs component-local.
- [ ] Documentation consolidation proceeds: media -> figures, pilot/evaluation -> evidence, requirements + architecture/decisions kept as supporting, releases pre-current-major moved to `archive/`.
- [ ] Each existing MD file's unique content is captured in the consolidation matrix before deletion.
- [ ] `docs/DER_System_Documentation.md` outline accepted as the structure for Phase 7.
