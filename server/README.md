# DER Server

Spring Boot module. Runs the DHIS2-compatible `/api/*` emulator, the DER-native `/edge-api/v1/*` routes, the operation journal + drain worker, the Quartz scheduler, Flyway migrations, and embeds the admin UI as a classpath resource.

Target domain packages (plan section 5): `analytics · common · data · integration · management · metadata · network · security · sync · validation · workflow`.

---

## Contents

- [Prerequisites](#prerequisites)
- [Build + run](#build--run)
- [Package layout](#package-layout)
- [Database and Flyway](#database-and-flyway)
- [Configuration](#configuration)
- [API surfaces](#api-surfaces)
- [Testing](#testing)
- [Admin UI integration](#admin-ui-integration)
- [Common tasks](#common-tasks)

## Prerequisites

| Tool | Version |
|---|---|
| JDK | 21 (OpenJDK) |
| Maven | 3.9.x (via `./mvnw` wrapper) |
| PostgreSQL | 17 |
| DHIS2 (optional, for integration) | 2.41 - 2.44+ |

Default local setup:
- DHIS2 2.44-SNAPSHOT on Tomcat 10, `:8080`
- PostgreSQL 17 on `:5432`
- DER state in a separate `der` database
- Server listens on `:8085`

## Build + run

```bash
# Compile + test
./mvnw test

# Package the fat jar (target/der-server-<version>.jar)
./mvnw package -DskipTests

# Run directly
java -jar target/der-server-*.jar

# Safe-swap restart during development (avoids fat-jar classloader wedge)
bash ../scripts/dev/restart_der_server.sh
```

The restart script copies the freshly-packaged jar to `~/.der/current-der-server.jar` so a parallel `./mvnw verify` rebuild of `target/der-server-*.jar` cannot invalidate the running JVM's open file handle.

## Package layout

```
src/main/java/ug/ac/mak/der/
├── DerApplication.java              # @SpringBootApplication entry
├── ClockConfig.java                 # Shared Clock bean
├── Generated.java                   # Jacoco exclusion marker
│
├── analytics/                       # Query planning + columnar store
│   ├── column/                      # Segment manifest/sink/governor (~69 files)
│   ├── engine/                      # Materialiser, period enumerator, ...
│   ├── distributed/ expression/ publication/ reconciliation/ replay/
│   ├── benchmark/ dlq/ drilldown/
│   └── Analytics{Controller,EngineController}.java
│
├── common/
│   ├── config/                      # LocaleProperties, TemporalContext
│   └── util/                        # DhisPeriodCodes
│
├── data/
│   ├── aggregate/                   # AggregateDataValue, OperationJournal*
│   │   ├── approval/                # Approval records + requirements
│   │   └── completion/              # DatasetCompletionController
│   ├── attribution/                 # CapturedByResolver
│   ├── draft/                       # Draft + ScheduledDraftPublishService
│   ├── event/                       # Event + divergence classifier
│   └── tracker/                     # TrackedEntity, Enrollment, TrackerEvent
│       ├── referral/                # Referral inbox + ingest + escalation
│       └── relationship/            # Relationship admin + diagnostics
│
├── integration/
│   └── dhis2/                       # Compat engine + reference client + emulator
│       ├── compatibility/           # Version profiles V241-V244 + probe
│       └── emulator/                # 45+ /api/* controllers
│
├── management/
│   ├── activity/ adminui/ applications/ devices/ lifecycle/
│   ├── messaging/ monitoring/ ops/ packaging/ provisioning/
│   ├── scheduler/                   # Quartz jobs (TrackerImportWorker, ...)
│   └── settings/ system/ testing/
│
├── metadata/
│   ├── category/                    # COC validator
│   ├── organisation/                # Org-unit binding + scope interceptor
│   └── period/                      # Period parser
│
├── network/                         # Discovery, connectivity, mesh
│   └── peer/                        # Peer lifecycle + attestation
│
├── security/
│   ├── audit/                       # Security audit chain
│   ├── auth/                        # Login + MFA + role management
│   ├── breakglass/                  # Admin break-glass flow
│   └── compliance/                  # Compliance snapshots
│
├── sync/
│   ├── backup/                      # Backup + restore + PITR + WAL archive
│   ├── conflict/                    # Conflict review
│   ├── drift/                       # Drift detection
│   ├── journal/                     # Operation journal publisher + worker
│   ├── p2p/                         # Metadata-over-P2P
│   └── pull/                        # Aggregate / event / tracker pullers
│
├── validation/                      # Rule engine (Lexer, Parser, AST, Evaluator)
│
└── workflow/                        # Workflow definition + execution + rules
    ├── capture/                     # CaptureFormController
    ├── composite/                   # Domain composite actions
    └── contribution/                # Workflow contribution events
```

Structural reshuffle details: [`docs/evidence/phase1_server_packages_matrix.md`](../docs/evidence/phase1_server_packages_matrix.md).

## Database and Flyway

- Migrations: [`src/main/resources/db/migration/`](src/main/resources/db/migration/) -- 137 files, `V001` -> `V137`.
- Flyway loads from `classpath:db/migration`; config in `src/main/resources/application.yml`.
- **Migrations are immutable.** Never rename, renumber, edit or reorder applied ones -- Flyway CRC32 is content-derived.
- Schema corrections require a new numbered migration + review + backup + upgrade test.

Highest numbered migrations:

| Version | Description |
|---|---|
| `V133` | `controlled_sync_defaults` |
| `V134` | `operation_provenance_and_idempotency` |
| `V135` | `workflow_run_blocking_reason` |
| `V136` | `program_rule_created_event` (Gap #7) |
| `V137` | `tracker_async_jobs_persistent_queue` (Gap #4) |

SHA-256 checksums for the tail: [`docs/evidence/phase0_baseline.md` section 5](../docs/evidence/phase0_baseline.md).

## Configuration

Primary file: `src/main/resources/application.yml`. Common environment overrides:

| Variable | Effect |
|---|---|
| `DER_ADMIN_UI_DIST` | Filesystem dir for the admin UI build output (default `admin-ui/dist`) |
| `DER_SECURITY_SECRET_KEY` | Secret-envelope sealing key; unset = pass-through (dev only) |
| `SPRING_DATASOURCE_URL` | Postgres JDBC URL (default `jdbc:postgresql://localhost:5432/der`) |
| `SPRING_DATASOURCE_USERNAME` | -- |
| `SPRING_DATASOURCE_PASSWORD` | -- |

A `.env.local` at the repo root is sourced by `scripts/dev/restart_der_server.sh`.

## API surfaces

**DHIS2-compatible `/api/*`** -- served by `integration/dhis2/emulator/*Controller`. Lets unmodified DHIS2 web apps and the Android Capture app talk to DER with no changes. Shape matches the pinned DHIS2 version per the compat engine.

**DER-native `/edge-api/v1/*`** -- consumed by DER's own admin UI and client runtime. Owned by the distributed controllers across every domain package (see [`docs/evidence/phase1_controllers_matrix.md`](../docs/evidence/phase1_controllers_matrix.md) for the 89-controller map).

Verified compat surfaces post gap-closures:
- `GET/POST /api/dataValueSets` (aggregate; DELETE via blank value)
- `POST /api/events`, `POST /api/tracker` (events + tracker; combined bundle; async jobs; deletion)
- `GET /api/tracker/enrollments`, `GET /api/tracker/relationships`
- `GET/DELETE /api/tracker/jobs/{id}` (async import jobs)

## Testing

```bash
./mvnw test                      # full suite -- 2925 tests at HEAD
./mvnw test -Dtest=X,Y           # targeted
./mvnw -q compile                # compile only
```

Test organisation mirrors `main/` packages. NFR scenarios under `src/test/java/ug/ac/mak/der/nfr/` with specs at [`docs/specifications/nfr/`](../docs/specifications/nfr/).

## Admin UI integration

[`admin-ui/`](admin-ui/) is a separate Vite + React build. Its `dist/` is embedded into the fat jar at build time via the `maven-resources-plugin` block in `pom.xml`. `AdminUiController` serves the SPA shell from the classpath at `/admin/**`.

**Build order** when packaging for distribution:

```bash
cd admin-ui && DER_ADMIN_UI_BASE=/admin/ npm run build
cd ..       && ./mvnw package -DskipTests
```

See [`admin-ui/README.md`](admin-ui/README.md).

## Common tasks

| Task | Command |
|---|---|
| Add a Flyway migration | create `src/main/resources/db/migration/V138__<desc>.sql`; never edit applied ones |
| Add a controller to domain `X` | place under `src/main/java/ug/ac/mak/der/<X>/`; component scan picks it up |
| Diagnose Spring context failure | check `/tmp/der-server-*.log` for `Caused by:` chain |
| Verify Flyway state | `psql -d der -c "SELECT version, description, success FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 10"` |
| Reset local dev DB | `psql -d postgres -c "DROP DATABASE der; CREATE DATABASE der;"`, then restart server |
