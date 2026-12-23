# DER -- DHIS2 Edge Runtime

> Design and Implementation of a Conflict-Aware Edge Synchronisation Runtime for Offline-First Distributed DHIS2 Workflows. MSc DCSE research prototype, Makerere University. DHIS2 reference range 2.41-2.44+.

DER lets a Local Area Network keep running DHIS2 workflows when the Wide Area Network goes dark. It emulates DHIS2's `/api/*` surface at every clinic, speaks the DHIS2 shape to standard DHIS2 apps and devices, journals every change, resolves conflicts explicitly, drains back to a central DHIS2 installation when connectivity returns, and pulls data back the other way to reconcile.

**Authoritative documentation**: [`docs/DER_System_Documentation.md`](docs/DER_System_Documentation.md).

## Quick start

```bash
# Server tests
cd server && ./mvnw test

# Admin UI (served by server, built independently)
cd server/admin-ui && npm install && npm test -- --run && npm run build

# Client runtime
cd client/runtime && npm install && npm test -- --run

# Agent (DHIS2-side probe)
cd agent && mvn test
```

Local run requires PostgreSQL 17 and (optionally) a DHIS2 2.44-SNAPSHOT on Tomcat 10 for integration tests. See [section 18 Build, installation, configuration and deployment](docs/DER_System_Documentation.md#18-build-installation-configuration-and-deployment).

## Repository layout

```
agent/                DHIS2 edge agent
client/{apps,mobile,runtime,sdk}
deployment/{nginx,packages,pilot,postgresql,scripts,systemd,tls}
docs/                 single authoritative manual + supporting specs, ADRs, evidence
scripts/              repo-wide checkers + dev utilities + research evaluation
server/               Spring Boot module (+ admin-ui/, + Flyway migrations)
tests/                cross-component tests
```

Full feature-to-source index is in [section 4 of the manual](docs/DER_System_Documentation.md#4-repository-map-and-feature-to-source-index).

## Contributing

- Tests must pass: server (`./mvnw test`), admin UI + client (`npm test -- --run`).
- Follow conventional commits; keep refactor / feat / fix / docs / test atomic.
- Add JavaDoc on public API; TSDoc on exported TypeScript contracts.
- Never commit secrets, patient data, or built artefacts.

See [`CONTRIBUTING.md`](CONTRIBUTING.md) and [section 19 of the manual](docs/DER_System_Documentation.md#19-developer-guide-coding-conventions-and-feature-changes).

## License

See [`LICENSE`](LICENSE).
