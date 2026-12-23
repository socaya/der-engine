# DHIS2 Edge Agent

Upstream broadcast agent for the DHIS2 Edge Runtime (ADR-0029). Runs alongside a central DHIS2 installation, polls `/api/metadata?filter=lastUpdated:gt:...`, and notifies every registered DER edge the moment DHIS2 metadata changes so the edges can schedule an immediate `MetadataSyncJob` instead of waiting for the next scheduled sync.

Separate deployable from the DER server because it has a different operational lifecycle (one agent, many edges) and runs beside DHIS2 rather than beside PostgreSQL + the DER edge.

Path post-restructure: `agent/` (was `agents/dhis2-edge-agent/`).

---

## Status

Alpha scaffold. The Spring Boot shell compiles and runs; metadata polling + webhook dispatch to registered edges land in subsequent alphas. See [`docs/architecture/decisions/0029-dhis2-edge-agent.md`](../docs/architecture/decisions/) for the target design.

## Prerequisites

| Tool | Version |
|---|---|
| JDK | 21 |
| Maven | 3.9.x |
| DHIS2 | 2.41 - 2.44+ (reachable over HTTP from the agent host) |

## Build + run

```bash
# Build the jar
cd agent && mvn package

# Run
java -jar target/dhis2-edge-agent-*.jar

# Tests (currently none -- the scaffold has no test sources yet)
mvn test
```

Configuration lives at [`src/main/resources/application.yml`](src/main/resources/application.yml). At minimum set the upstream DHIS2 URL + credentials and the list of registered edge endpoints.

## Protocol

The agent runs a scheduled poll against central DHIS2:

```
GET /api/metadata?filter=lastUpdated:gt:<last-seen>
```

When the response contains changed objects, it fans out to every registered edge:

```
POST <edge>/edge-api/v1/sync/notify
Content-Type: application/json
{
  "objects": ["<uid1>", "<uid2>", ...],
  "kinds":   ["dataElement", "optionSet", ...]
}
```

Each edge's `MetadataSyncController` (`server/src/main/java/ug/ac/mak/der/sync/MetadataSyncController.java`) receives the notification and schedules an immediate `MetadataSyncJob` for the specified objects. The edge's regular scheduled poll is unaffected; the agent shaves latency between a metadata change on central and the metadata appearing on the edge.

## Deployment

- Package via `mvn package` -> `target/dhis2-edge-agent-<version>.jar`.
- Deploy as a Linux service (systemd unit or similar) on the same host network segment as central DHIS2 so latency is low and the credentials never cross the WAN.
- Edges register themselves out-of-band (admin-UI managed) so the agent only broadcasts to approved edges.

## Open vs. shipped

| Item | Status |
|---|---|
| Spring Boot scaffold | ✅ shipped |
| `application.yml` config shape | ✅ shipped |
| DHIS2 metadata poll loop | 🚧 planned |
| Edge registry + fan-out | 🚧 planned |
| Retry + backoff + DLQ | 🚧 planned |
| Audit + metrics | 🚧 planned |

## Pointers

- ADR: [`docs/architecture/decisions/0029-dhis2-edge-agent.md`](../docs/architecture/decisions/)
- Edge-side consumer: [`server/src/main/java/ug/ac/mak/der/sync/MetadataSyncController.java`](../server/src/main/java/ug/ac/mak/der/sync/MetadataSyncController.java)
