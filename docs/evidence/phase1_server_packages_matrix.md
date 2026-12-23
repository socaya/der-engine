# DER Phase 1 -- Server Package Migration Matrix

Scope: every top-level Java package under `server/src/main/java/ug/ac/mak/der/`, classified against the target ownership in `development/restructuring-plan.md` section 5 and section 5.8. File counts from `find` at commit `18fc2e48`; test counts are the parallel directory under `src/test/java/ug/ac/mak/der/`.

**Target domain names** (section 5): `metadata · data/{aggregate,event,tracker} · validation · workflow · sync · integration/dhis2 · security · network · analytics · management · common`.

| # | Current package | Main (java) | Tests | Disposition | Target ownership | Rationale / notes |
|---|---|---:|---:|---|---|---|
| -- | *(top-level)* `DerApplication.java`, `ClockConfig.java`, `Generated.java` | 3 | -- | **KEEP** | `ug.ac.mak.der/` | section 5 target layout keeps application entry at package root. |
| 1 | `analytics` | 131 | 64 | **KEEP + INVESTIGATE** | `analytics/` | section 5.7 -- isolate HTTP from query construction. Subpackages: `column/` (69 files -- segment/manifest/sink/governor -- clearly its own feature), `engine/` (20), `distributed/` (10), `expression/` (7), `reconciliation/` (6), `publication/` (6), `benchmark/` (4), `dlq/` (3), `drilldown/` (2), `replay/` (1). Confirm `column/` deserves its own subdomain or merges into `engine/`. The 113 KB `AnalyticsEngineController` in `web/` (plan section 3) moves *into* `analytics/` as a thinner adapter. |
| 2 | `web` | 90 | 45 | **SPLIT** | Controllers redistributed to each owning domain | 89 `*Controller.java` files + 1 `SystemHealthResponse`. section 5.8: "controllers distributed to owning domains". Produce a per-controller target-package map (next artefact: `phase1_controllers_matrix.md`). |
| 3 | `workflows` (plural) | 76 | 62 | **SPLIT + MERGE** | `data/aggregate · data/event · data/tracker · sync · workflow` | section 5.4 says merge `workflow` + `workflows` by responsibility. Current children: `aggregate/`(7) -> `data/aggregate`; `events/`(5) -> `data/event`; `tracker/`(13) -> `data/tracker`; `journal/`(13) -> `sync/journal`; `backup/`(12) -> `sync/backup` or `management/backup` (decide via actual use); `referral/`(8) -> likely `workflow/referral` or `data/referral`; `drafts/`(3) -> `data/*` depending on scope; `periods/`(3) -> `metadata/period` (section 5.1); `pull/`(6) -> `sync/pull`; `coc/`(1) -> `metadata/category`; `composites/`(3) -> classify after reading. `ActivityService.java` + `SyncStatusService.java` at root -> `management/activity` and `sync` respectively. |
| 4 | `dhis2emulator` | 47 | 24 | **MERGE** | `integration/dhis2/emulator/` | section 5.8 maps `dhis2 + dhis2emulator` -> `integration/dhis2`. Keep emulator clearly labelled (section 5.6: "prevent accidental production use"). Contains the `/api/*` controllers added in the Gap #1-#9 work (Tracker enrolments/relationships/jobs, DataValueSets, ...). 36 controllers + 11 supporting services. |
| 5 | `security` | 36 | 31 | **KEEP** | `security/` | section 5.6 target domain. Strong test coverage; low migration risk. |
| 6 | `workflow` (singular) | 32 | 12 | **MERGE** | `workflow/` | Merges with the non-data/non-sync subset of `workflows/` (plural). Contains `CaptureWorkflow*` (section 5.4 ownership). Gap-#7 `ProgramRuleCreatedEventService` lives here too; verify it belongs in `workflow/` vs `validation/`. |
| 7 | `dhis2` | 26 | 12 | **MERGE** | `integration/dhis2/` | Pairs with `dhis2emulator`. Owns the reference client, compatibility engine config and connection config. `compatibility/` subpackage stays nested. |
| 8 | `metadata` | 20 | 9 | **KEEP** | `metadata/` | section 5.1 target. Consider splitting into `organisation/category/dataelement/dataset/program/indicator` only *if* populated (section 5.1: "introduce only where populated"). Current contents are flat -- likely stays flat. |
| 9 | `apps` | 20 | 18 | **MOVE** | `management/applications/` | section 5.8. Includes `central/` subpackage for central-app sync + `AppBundleArchive`, `AppInstaller`, `AppStaticHandler`, `AppSigningKeyService`, repos. |
| 10 | `scheduler` | 19 | 6 | **MOVE** | `management/scheduler/` | section 5.8: "scheduler, messaging -> management or owning domain". The gap-#4 `TrackerImportWorker` is here -- verify after move that the worker's JobKey registration path still matches. |
| 11 | `network` | 15 | 2 | **KEEP** | `network/` | section 5.6 target. Only 2 test files -- flag for Phase 2 test-gap list. |
| 12 | `sync` | 11 | 2 | **KEEP + grow** | `sync/` | section 5.5 target. Currently small because most sync logic lives in `workflows/journal`, `workflows/pull` and journal-publisher classes. Will absorb those during the `workflows/` split (row 3). Flag: ensure the operation-journal entity is *one* owner, not duplicated. |
| 13 | `rules` | 11 | 7 | **SPLIT** | `validation/` (most) + `workflow/` (transition rules) | section 5.8: "validation or workflow according to rule purpose". Contains `ValidationRuleEvaluator`, `ProgramRuleEvaluator`, deferred-ledger, expression helpers. Gap-#8 + Gap-#9 landed here. |
| 14 | `orgunit` | 9 | 7 | **MOVE** | `metadata/organisation/` | section 5.8. Orgunit scope/interceptor is close to a cross-cutting concern -- check whether `OrgUnitScopeInterceptor` is a Spring MVC interceptor (keep near the HTTP entry point if yes) or a pure metadata read (keep under metadata). |
| 15 | `device` | 7 | 4 | **MOVE** | `management/devices/` | section 5.8. |
| 16 | `messaging` | 6 | 0 | **INVESTIGATE** | `management/messaging/` *or* owning domain | section 5.8: "messaging belongs to its actual owner". Confirm whether this is operator messaging (devices ping ops) or in-app patient messaging before choosing target. Zero tests -- add coverage during move. |
| 17 | `ops` | 5 | 3 | **MOVE** | `management/monitoring/` *or* `deployment/` | section 5.8. Decide by inspecting: runtime observability stays in `management`, build-time/deploy helpers go to `deployment/`. |
| 18 | `approval` | 4 | 4 | **MOVE** | `data/aggregate/approval/` | section 5.8: "approval -> data/aggregate, subject to actual approval scope". Confirm DHIS2 approval is aggregate-only (per DHIS2 docs) before anchoring here. |
| 19 | `attribution` | 3 | 3 | **SPLIT** | `metadata/` (static) + stays in `common/` (transactional) | section 5.8. `CaptureRunAttribution` style classes stay with data; declarative metadata attribution moves to metadata. |
| 20 | `locale` | 2 | 1 | **MOVE** | `common/config/` | section 5.8 when generic; or an owning feature if content-specific. Only 2 files -- low cost. |
| 21 | `fleet` | 2 | 0 | **MOVE** | `management/devices/` | section 5.8 pairs fleet with devices. Zero tests -- flag. |
| 22 | `build` | 2 | 2 | **INVESTIGATE** | `common/` (if runtime) *or* removed (if generated only) | section 5.8: "build, packaging -> build configuration or deployment; retain runtime classes if required". Inspect whether these classes are compile-time only. |
| 23 | `util` | 1 | 1 | **MOVE** | `common/` or the one caller's package | section 5.8. Single-file packages are a smell -- move it to the one caller unless multiple domains use it. |
| 24 | `testing` | 1 | 0 | **INVESTIGATE** | `src/test/...` *or* `common/testing/` | section 5.8: "test sources unless a justified runtime test facility". Open it and decide. |
| 25 | `packaging` | 1 | 0 | **MOVE** | `deployment/` *or* removed | section 5.8. Only a single file. |
| 26 | `observability` | 1 | 0 | **MOVE** | `management/monitoring/` | section 5.8. Pair with `ops/`. |
| 27 | `hardware` | 1 | 0 | **MOVE** | `management/devices/` | section 5.8. |
| 28 | `compliance` | 1 | 0 | **MOVE** | `security/compliance/` | section 5.8: "security, compliance -> security". |
| -- | *(test-only)* `nfr` | -- | 12 | **KEEP** | `src/test/.../nfr/` | Non-functional regression harness. Already test-only; no main counterpart. |

## Target-domain file budgets (rolled up)

| Target domain | Est. main Java count after moves |
|---|---:|
| `analytics/` | ~131 + relocations from `web/` | 
| `data/{aggregate,event,tracker}/` | ~25 (from `workflows/*`) + relocations |
| `workflow/` | ~32 + ~15 (post-`workflows/` split) + `rules/` transition rules |
| `sync/` | ~11 + ~25 (journal + pull + backup if co-located) |
| `integration/dhis2/` | ~73 (`dhis2` + `dhis2emulator`) |
| `security/` | ~36 + 1 (compliance) |
| `network/` | ~15 |
| `metadata/` | ~20 + ~9 (orgunit) + period/coc |
| `management/` | `apps`(20) + `scheduler`(19) + `device`(7) + `messaging`(6) + `ops`(5) + `fleet`(2) + `observability`(1) + `hardware`(1) ~ 61 |
| `validation/` | ~11 (rules) minus transition subset |
| `common/` | `locale`(2) + `util`(1) + maybe `build`(2) + `attribution` residue ~ <= 10 |
| `web/` | **dissolved** (0 -- distributed per controller map) |

## Dependencies / cycles to watch (per section 6)

Based on the current package layout the following cycles are *likely* present and must be measured before Phase 3:

1. **`web` -> every domain -> `web` DTOs** -- expected and acceptable once `web/` dissolves.
2. **`workflows/*` ↔ `workflow` ↔ `rules`** -- section 5.4 says merge by responsibility. Measure call direction before splitting; a repeated two-way edge may hide a missing orchestration layer.
3. **`analytics` ↔ `metadata`** -- analytics reads a lot of metadata. Confirm it only reads, never writes.
4. **`sync` ↔ `workflows/journal`** -- once journal moves into sync this becomes internal; before then the edge is cross-package.
5. **`dhis2` ↔ `dhis2emulator`** -- must become a parent/child under `integration/dhis2/` without the emulator depending on the live client's concrete classes.

Capture actual edge directions via `jdeps` or equivalent in Phase 2 kickoff.

## Known risky items (anchor Phase 2 work)

| Hotspot | Current home | Why it matters |
|---|---|---|
| `AnalyticsEngineController` (113 KB per plan section 3) | `web/` | Carries query logic; section 5.7 says isolate HTTP from queries. **SPLIT** into controller(s) + analytics/engine services. |
| `DataModuleController` (100 KB per plan section 3) | `web/` | Mixes aggregate/Event/Tracker; section 5.2 requires separation. **SPLIT** per data domain. |
| `CaptureWorkflowController` (58 KB) + `CaptureFormService` (52 KB) | `web/` + `workflow/` | section 5.4 ownership. Verify service dependency before moving. |
| `ProgramRuleEvaluator` (48 KB) | `rules/` | Gap-#7/#8/#9 landed here; cross-stage behaviour and unsupported actions are documented but complex. Target `validation/`. |
| `OperationJournalRepository` + publishers | `workflows/journal/` | Core sync contract. Move into `sync/journal/` as an *atomic* commit; no straddling. |

## Approval items for this artefact

- [ ] The per-package dispositions above are accepted as the target ownership for Phase 3.
- [ ] The `web/` dissolution into per-domain controllers proceeds via a *separate* per-controller matrix (`phase1_controllers_matrix.md`).
- [ ] `workflows/` (plural) splits per its 11 subdirectories, **not** as a single wholesale move.
- [ ] Phase 2 will run `jdeps` (or equivalent) to confirm cycle count before Phase 3 code moves.
- [ ] Any remaining INVESTIGATE row is resolved by peeking at the class file and amending this matrix before Phase 3 touches that package.
