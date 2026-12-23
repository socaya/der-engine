# Scripts

Repo-wide developer utilities and the research evaluation harness. Operational install / upgrade / rollback scripts live under [`../deployment/scripts/`](../deployment/scripts/) -- this tree is for things the developer runs locally.

---

## Contents

```
scripts/
├── check_registers.py              # Validates docs/requirements registers + traceability matrix
├── check_structure.py              # Validates the repo layout + screen inventory
├── check_version_consistency.py    # Confirms VERSION file matches pom.xml + package.json
├── test_check_registers.py         # Unit tests for check_registers.py
├── test_check_version_consistency.py
├── verify_dhis2_reference.py       # Confirms the pinned DHIS2 reference matches integration tests
├── run_all_checks.sh               # Aggregator -- runs everything above + evaluation suite
│
├── dev/                            # Developer loops
│   ├── restart_der_server.sh       # Safe-swap restart (used by the CLAUDE.md memory)
│   ├── install_capture_app.sh      # Local install of the capture app bundle
│   └── macos_der_local.sh          # Boots a full local DER stack on macOS
│
├── evaluation/                     # Research evaluation harness
│   ├── der_bench.py                # Performance benchmark
│   ├── check_bench_budget.py       # Checks benchmark vs a pinned budget
│   ├── test_check_resource_budget.py
│   ├── fr04_02_app_shell_surface.py
│   ├── fr17_scenario_matrix.py
│   ├── nfr_sweep.sh                # Sweeps all NFR scenarios
│   ├── nfr_harness.sh
│   ├── soak.sh                     # Long-running soak test
│   ├── test_backup_integrity.py
│   ├── test_resource_sampler.py
│   ├── test_export_experiment.py
│   ├── check_workflow_regression.py
│   └── fixtures/                   # Synthetic fixtures (no live data)
│
├── lint/                           # Repo-wide lint helpers
│
└── seeds/                          # DB seed data for local dev
```

## Quality-gate aggregator

```bash
bash scripts/run_all_checks.sh
```

- Runs `check_*.py` + `verify_dhis2_reference.py`.
- Runs the server unit suite (`cd server && ./mvnw -DskipITs test`).
- Runs the evaluation harness (`scripts/evaluation/*`).
- Writes a per-run report to `docs/evaluation/evidence/<phase>/<commit>/gate-report.{md,json}`.

The report shape is stable so researchers can diff across commits. Each run appends to the per-commit bucket -- rerun safely.

## Developer loops

### Restart the DER server safely

```bash
bash scripts/dev/restart_der_server.sh
```

- Kills any live `java -jar` for the DER server.
- Copies `server/target/der-server-*.jar` to `~/.der/current-der-server.jar` (stable path that won't be invalidated by a parallel `./mvnw verify` rebuild).
- Sources `.env.local`.
- Starts the server with `nohup`, logs to `/tmp/der-server-<ts>.log`.
- Waits for `/edge-api/v1/system/health` to respond.
- Runs a sentinel probe (`/edge-api/v1/apps` + `/edge-api/v1/apps/signing-key`) to force lazy class loads and catch the fat-jar classloader wedge that `/system/health` alone can't.

This is referenced from the CLAUDE.md memory; do not move it without updating the memory entry.

### Local full stack on macOS

```bash
bash scripts/dev/macos_der_local.sh
```

Starts PostgreSQL 17, DHIS2 2.44-SNAPSHOT (Tomcat 10), the DER server, and leaves them running. Idempotent -- safe to rerun.

### Install a capture app bundle

```bash
bash scripts/dev/install_capture_app.sh
```

Builds `client/apps/capture/dist/bundle.js` and uploads it to a running local DER via the admin API. Useful during capture-app development to iterate on bundles without going through the admin UI.

## Research evaluation harness

`scripts/evaluation/` contains the executable side of the evaluation protocol described in [`docs/evaluation/`](../docs/evaluation/) and [`docs/DER_System_Documentation.md` section 20](../docs/DER_System_Documentation.md#20-testing-research-methodology-and-reproducibility).

Each script writes JSON + Markdown reports to `docs/evaluation/evidence/<phase>/<commit>/` so results are reproducible, comparable across commits, and preserved in-tree.

Typical use:

```bash
# Single scenario
python3 scripts/evaluation/der_bench.py

# Full sweep
bash scripts/evaluation/nfr_sweep.sh

# Long soak
bash scripts/evaluation/soak.sh
```

## Checkers

All three checkers are idempotent and safe to run anywhere in the tree.

- `check_registers.py` -- asserts every FR / NFR in `docs/requirements/traceability-matrix.csv` has a matching register entry under `docs/requirements/`.
- `check_structure.py` -- asserts the top-level repo layout matches the declared target (plan section 4) and that every UI screen in the register has a matching file under `server/admin-ui/src/screens/`.
- `check_version_consistency.py` -- asserts the root `VERSION` file matches the `<version>` in `server/pom.xml` and the `"version"` in every `package.json`.
- `verify_dhis2_reference.py` -- asserts the `<dhis2.reference.version>` property in `server/pom.xml` matches the integration-test expectations.

## Lint

`scripts/lint/` wraps the per-tooling lint runs (ESLint for admin-ui + client, Checkstyle via Maven for server) in a single invocation so a developer can lint locally without remembering 3 different commands.

## Seeds

`scripts/seeds/` ships tiny JSON fixtures for local dev: a minimal org-unit tree, three sample datasets, a handful of tracker programmes, and matching users. The server's dev profile loads them if the DB is empty on first boot.

## Pointers

- Operational install / upgrade / rollback: [`../deployment/scripts/`](../deployment/scripts/)
- Research methodology: [`../docs/evaluation/phase-08-methodology.md`](../docs/evaluation/phase-08-methodology.md)
- Evidence tree: [`../docs/evaluation/evidence/`](../docs/evaluation/evidence/)
