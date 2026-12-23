# DER Phase 1 -- Summary and Exit-Gate Review

Branch: `refactor/der-engine-structure`
Baseline tag: `pre-restructure-baseline` -> `eb777feb`
Phase 1 commit range: `18fc2e48..` (current HEAD)

## Artefacts produced

| File | Purpose |
|---|---|
| `phase0_baseline.md` | Baseline toolchain, inventory, test outcomes (5 361 / 5 361) |
| `phase1_top_level_matrix.md` | 16 root directories -> target disposition |
| `phase1_server_packages_matrix.md` | 28 server packages -> target domain |
| `phase1_controllers_matrix.md` | 89 `web/*Controller.java` -> owning domain |
| `phase1_frontend_matrix.md` | admin-ui, client, apps, mobile dispositions |
| `phase1_database_scripts_docs_matrix.md` | DB/Flyway, scripts, deployment, 562 MD files |
| `phase1_api_clients_overlap.md` | 20 duplicated functions admin-ui ↔ client; apps raw-fetch sites |
| `phase1_tests_classification.md` | `tests/` is spec-only; relocate to `docs/specifications/nfr/` |
| `phase1_investigate_resolutions.md` | Closes INVESTIGATE items + corrections to earlier matrices |

## Phase 1 exit-gate status (per plan section 12)

> *"Every tracked item classified; target map approved."*

| Gate item | Status |
|---|---|
| Every tracked file classified | ✅ By bucket (top-level dir -> domain -> file set). No `INVESTIGATE` rows remain open; corrections in `phase1_investigate_resolutions.md`. |
| Target map approved | ⏳ Awaiting your review of the nine artefacts above. |

## Key numbers Phase 1 established

- **Repository**: 2 632 tracked files across 16 top-level directories.
- **Server**: 915 Java sources in ~28 packages; 90-file `web/` dissolves into 7 target domains (14 DATA, 20 MGMT, 15 SYNC, 10 WF, 9 SEC, 6 META, 3 INT, 2 ANAL, 7 NET).
- **Frontend**: five oversized files targeted for split -- admin-ui `CapabilityScreens.tsx` (5 742), `edgeApi.ts` (4 343), `client/Help.tsx` (3 760), `apps/data-entry/index.tsx` (7 831), `apps/capture/EventSheetPage.tsx` (2 925).
- **API duplication**: 20 overlapping functions between admin-ui's and client's `edgeApi.ts`.
- **Documentation**: 562 MD files; 328 of them under `docs/releases/`. Plan section 9 requires a single authoritative manual.
- **Database**: 137 Flyway migrations, currently copied from `database/migrations/` to `classpath:db/migration` by `server/pom.xml:172-180`. Target: move the files into `server/src/main/resources/db/migration/` and drop the copy step.

## Material risks accepted into Phase 2 planning

1. **Flyway checksum stability**: content is unchanged, but Phase 2 must verify against a real DER database before and after the physical move.
2. **Admin-ui / client overlap resolution** touches two apps + SDK + the admin-ui split; the sequence matters.
3. **`web/` dissolution** affects 89 files touching controllers used by both admin-ui and apps -- any URL change is a user-visible breakage.
4. **Oversized controller/screen decomposition** is deferred to separate, approved commits after their behaviour-preserving moves.
5. **Toolchain gaps** (Android SDK, bun) mean Phases 6 (mobile) and 8 (research evaluation) are **NOT RUN** on this dev machine.

## Phase 2 entry prerequisites (gate to Phase 2)

Before any file physically moves:

- [ ] Review and approve the eight Phase 1 matrices.
- [ ] Settle ambiguous controllers (MetadataP2pSync, PeerOperations, WorkflowRun vs CaptureWorkflow, SyncStatus route).
- [ ] Verify the Flyway checksum set against a running DER database.
- [ ] Produce `jdeps` dependency snapshot (or equivalent) so Phase 2 can report cycles before/after each move.
- [ ] Confirm no CI path filter breaks under the proposed root reshuffle (`.github/workflows/*` paths grep).

Phase 2 is a sequence of small, behaviour-preserving mechanical moves, one target domain per commit, each followed by `./mvnw test`, `admin-ui/npm test`, `client/npm test`.

## Outstanding question for approver

The Phase 1 artefacts commit to a *target map*, not to any file movement. You can accept, reject or amend before Phase 2 begins. Flag any disposition you want changed and I'll amend the matrix in place before producing the Phase 2 kickoff plan.
