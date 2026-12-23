# DER -- DHIS2 Edge Runtime

> Design and Implementation of a Conflict-Aware Edge Synchronisation Runtime for Offline-First Distributed DHIS2 Workflows. MSc DCSE research prototype, Makerere University. DHIS2 reference range 2.41 - 2.44+.

[![Status](https://img.shields.io/badge/status-research%20prototype-blue)]()
[![DHIS2](https://img.shields.io/badge/DHIS2-2.41--2.44+-005daa)]()
[![JDK](https://img.shields.io/badge/JDK-21-orange)]()
[![Tests](https://img.shields.io/badge/server%20tests-2925%2F2925-success)]()

DER lets a Local Area Network keep running DHIS2 workflows when the Wide Area Network goes dark. It emulates DHIS2's `/api/*` surface at every clinic, speaks the DHIS2 shape to standard DHIS2 apps and devices, journals every change, resolves conflicts explicitly, drains back to a central DHIS2 installation when connectivity returns, and pulls data back the other way to reconcile.

**Authoritative manual**: [`docs/DER_System_Documentation.md`](docs/DER_System_Documentation.md) -- 22-chapter system documentation.

---

## Table of Contents

- [What DER does](#what-der-does)
- [Repository layout](#repository-layout)
- [Quick start](#quick-start)
- [Component READMEs](#component-readmes)
- [Research context](#research-context)
- [Testing](#testing)
- [Contributing](#contributing)
- [License](#license)

## What DER does

| Capability | Behaviour |
|---|---|
| **DHIS2 API emulation** | Serves `/api/*` for unmodified DHIS2 web apps and Capture apps against the pinned DHIS2 version (compat engine auto-routes 2.41 - 2.44+) |
| **Offline capture** | Aggregate reports, Event programs, Tracker (TEI + enrol + events + relationships) continue working with no central connectivity |
| **Durable journal** | Every mutation enqueues an atomic `OperationJournalEntry`; nothing is acknowledged before it's written to disk |
| **Drain + pull** | When WAN returns, a background worker drains pending operations upstream; a cursored puller reconciles state the other way |
| **Conflict classification** | `IN_SYNC` / `CENTRAL_DIVERGED` / `CENTRAL_DELETED` / `DUPLICATE_LOCAL` with explicit admin review |
| **Program-rule execution** | ASSIGN, SHOWERROR, SHOWWARNING, SETMANDATORYFIELD, HIDE/SHOW-*, SENDMESSAGE, SCHEDULEMESSAGE, CREATEEVENT -- unknown actions surface typed warnings, never silent failure |
| **Validation expressions** | `isNull · isNotNull · firstNonNull · greatest · least · avg · stdDev · median · percentileCont · log · log10 · if` -- evaluated locally |
| **P2P mesh** | Edge-server-down mode: devices exchange data peer-to-peer via WebRTC + mDNS until the edge server is reachable (ADR-0041) |
| **Backup + PITR** | Encrypted local backup, WAL archive, remote archive, restore worker, integrity verification |
| **Admin UI** | React + `@dhis2/ui`-free admin shell for devices, workflows, sync, security, analytics, settings |
| **Device-dispatched apps** | Signed ESM bundles (Ed25519) run inside the device client shell for data entry, event capture, tracker capture, analytics |

## Repository layout

Post Phase-3 restructure (see [`docs/plan.md`](docs/plan.md) for the restructure plan and [`docs/evidence/`](docs/evidence/) for the migration matrices):

```
der/
├── README.md                      # this file
├── CHANGELOG.md
├── CONTRIBUTING.md
├── LICENSE
├── VERSION
│
├── agent/                         # DHIS2-side probe / edge agent -> agent/README.md
│
├── client/                        # Device-side artefacts
│   ├── apps/                      # DER-dispatched apps -> client/apps/README.md
│   │   ├── analytics/
│   │   ├── capture/
│   │   ├── data-entry/
│   │   └── workflow-capture/
│   ├── mobile/                    # Native + WebView wrappers -> client/mobile/README.md
│   │   ├── android/               # Kotlin + Jetpack Compose (ADR-0041)
│   │   └── capacitor/             # Capacitor WebView over the PWA
│   ├── runtime/                   # Device client PWA -> client/runtime/README.md
│   └── sdk/                       # @der/app-sdk contract -> client/sdk/README.md
│
├── deployment/                    # Operational artefacts -> deployment/README.md
│   ├── nginx/                     # TLS termination
│   ├── packages/                  # .deb + portable tarball builders
│   ├── pilot/                     # Pilot deployment runbook
│   ├── postgresql/                # PG config
│   ├── scripts/                   # install/upgrade/rollback
│   ├── systemd/                   # Unit files
│   └── tls/                       # Cert generation
│
├── docs/                          # Authoritative documentation -> docs/README.md
│   ├── DER_System_Documentation.md       # the manual
│   ├── architecture/decisions/           # 42 ADRs
│   ├── evidence/                         # Phase-0 baseline + Phase-1 matrices + plan
│   ├── figures/                          # Diagrams and screenshots
│   ├── plan.md                           # Restructuring plan (historical)
│   ├── releases/                         # Current cycle at top; older under archive/
│   ├── requirements/                     # FR/NFR registers + traceability
│   ├── specifications/nfr/               # NFR scenario specifications
│   └── ui/                               # Screen register + per-screen specs
│
├── scripts/                       # Dev utilities + checkers -> scripts/README.md
│   ├── check_*.py                 # Repo-wide consistency checks
│   ├── dev/                       # Developer loops (restart_der_server.sh)
│   ├── evaluation/                # Research evaluation harness
│   ├── lint/                      # Lint helpers
│   ├── seeds/                     # Local-dev DB seeds
│   └── run_all_checks.sh
│
├── server/                        # Spring Boot server -> server/README.md
│   ├── admin-ui/                  # Vite + React admin UI -> server/admin-ui/README.md
│   ├── pom.xml
│   └── src/
│       ├── main/java/ug/ac/mak/der/      # 14 domain packages
│       ├── main/resources/db/migration/  # 137 Flyway migrations
│       └── test/java/
│
└── tests/
    └── smoke/                     # Cross-component smoke tests
```

## Quick start

### Prerequisites

| Tool | Version | Notes |
|---|---|---|
| JDK | 21 | OpenJDK; set `JAVA_HOME` |
| Maven | 3.9.x | Server uses the wrapper (`./mvnw`) |
| Node.js | 20.x | For admin-ui + client/runtime builds |
| PostgreSQL | 17 | Default DB; local dev uses `der` schema |
| Android SDK | 34+ | Only if building `client/mobile/android/` |

### One-command full test

```bash
# Server unit suite (2925 tests)
cd server && ./mvnw test

# Admin UI (1758 tests + typecheck)
cd server/admin-ui && npm install && npm test -- --run && npm run typecheck

# Client runtime (678 tests + typecheck)
cd client/runtime && npm install && npm test -- --run && npm run typecheck

# Agent build (no tests)
cd agent && mvn test
```

### Local server run

```bash
# Build the fat jar
cd server && ./mvnw package -DskipTests

# Build the admin UI dist (packaged into the jar via maven-resources)
cd server/admin-ui && DER_ADMIN_UI_BASE=/admin/ npm run build

# Restart the server (safe-swap via ~/.der/current-der-server.jar)
cd .. && bash scripts/dev/restart_der_server.sh

# Smoke-test
curl http://localhost:8085/edge-api/v1/system/health
open http://localhost:8085/admin/
```

Server listens on `:8085` by default. Admin UI is served from `/admin/` by the same process.

### Local client PWA

```bash
cd client/runtime && npm run build && npx vite preview --port 5174
open http://localhost:5174/
```

## Component READMEs

Each component has its own README with build, test, config and architecture detail.

| Path | Contents |
|---|---|
| [`server/README.md`](server/README.md) | Spring Boot module, 14 domain packages, Flyway, build + run + config |
| [`server/admin-ui/README.md`](server/admin-ui/README.md) | Admin shell (Vite + React), build, embed into server jar, API client |
| [`client/runtime/README.md`](client/runtime/README.md) | Device PWA, service worker, offline queue, app-dispatch shell |
| [`client/sdk/README.md`](client/sdk/README.md) | `@der/app-sdk` contract for dispatched apps |
| [`client/apps/README.md`](client/apps/README.md) | Index of the four DER-dispatched apps |
| [`client/mobile/README.md`](client/mobile/README.md) | Native Android + Capacitor WebView wrappers |
| [`agent/README.md`](agent/README.md) | DHIS2-side edge agent |
| [`deployment/README.md`](deployment/README.md) | nginx, systemd, PostgreSQL, TLS, packaging, install scripts |
| [`scripts/README.md`](scripts/README.md) | Repo-wide checkers, dev utilities, research evaluation |
| [`docs/README.md`](docs/README.md) | Index of the authoritative manual + supporting specs |

## Research context

DER is an MSc DCSE research prototype (not a certified clinical system). The research question: **can an edge runtime preserve DHIS2 workflow integrity under WAN partition, and reconcile losslessly when the WAN returns?**

- **Scope**: aggregate + Event + Tracker data; WAN-partitioned / LAN-intact; edge-server-down + P2P-only
- **Baseline**: pinned DHIS2 versions 2.41 - 2.44+ (compat profiles under `server/src/main/java/ug/ac/mak/der/integration/dhis2/compatibility/`)
- **Evaluation protocol**: see [`docs/evaluation/`](docs/evaluation/) + [`scripts/evaluation/`](scripts/evaluation/)
- **Pre-restructure revert point**: tag `pre-restructure-baseline` -> `eb777feb`
- **Proposal + methodology**: [`docs/proposal/`](docs/proposal/) and [`docs/delivery/`](docs/delivery/)

No live patient data is ever used for development or evaluation. See the restructuring plan [`docs/plan.md`](docs/plan.md) section 1 for the full scope-and-constraints statement and [`docs/DER_System_Documentation.md` section 22](docs/DER_System_Documentation.md#22-requirements-traceability-known-limitations-and-release-evidence) for the known-limitations disclosure.

## Testing

| Suite | Count | Command |
|---|---:|---|
| Server (JUnit) | 2 925 | `cd server && ./mvnw test` |
| Admin UI (vitest) | 1 758 | `cd server/admin-ui && npm test -- --run` |
| Client runtime (vitest) | 678 | `cd client/runtime && npm test -- --run` |
| **Total** | **5 361** | -- |

Additional suites:
- `tests/smoke/` -- cross-component smoke
- `server/src/test/java/ug/ac/mak/der/nfr/` -- NFR scenarios (spec'd under `docs/specifications/nfr/`)
- `server/admin-ui/e2e/` + `client/runtime/e2e/` -- Playwright (opt-in)

Repo-wide quality gate: `bash scripts/run_all_checks.sh` (outputs to `docs/evaluation/evidence/<phase>/<commit>/`).

## Contributing

See [`CONTRIBUTING.md`](CONTRIBUTING.md) and [section 19 of the manual](docs/DER_System_Documentation.md#19-developer-guide-coding-conventions-and-feature-changes).

- Tests must pass before committing: server + admin-ui + client.
- Follow conventional commits; keep `refactor` / `feat` / `fix` / `docs` / `test` atomic.
- No AI co-author trailers on commits (sole author convention).
- Never commit secrets, patient data, built artefacts (`dist/`), or runtime state (`analytics-store/`).
- Flyway migrations are **immutable** once applied -- schema corrections require a new migration.

## License

See [`LICENSE`](LICENSE).
