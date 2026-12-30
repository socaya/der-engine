# ADR-0044: Real-Time On-Edge Analytics and Central DataStore Mirroring

- **Status:** ACCEPTED
- **Date:** 2026-12-30
- **Extends:** ADR-0004, ADR-0005, ADR-0020
- **Migrations:** `V144__analytics_realtime_indexes.sql`

## Context

DHIS2 Data Visualizer, Dashboard, Maps, and Line Listing normally wait for scheduled central analytics table rebuilds. At the edge, clinics need immediate feedback as aggregate values, events, and tracker enrolments are captured locally — without depending on Central DHIS2's analytics engine and without overwhelming edge hardware under concurrent write bursts.

Separately, custom DHIS2 applications (such as `mu-hiv-tracker` and `eregisters`) store configuration and definitions in Central DHIS2's `/api/dataStore/{namespace}/{key}`. When run offline or through DER's emulator, unmirrored namespaces returned `404 Not Found`.

## Decision

1. **Real-Time On-Edge Analytics & Full Program Indicators (`V144`)**:
   - **Write-Path Protection**: `AnalyticsLiveIngester` uses an asynchronous coalescing micro-batch queue (bounded buffer, single-threaded drain) so high-rate capture never blocks transactional writes. Filter-flip and tombstone retractions keep materialised cells accurate on edits and deletes.
   - **Write-Epoch Caching & Query Governance**: `AnalyticsWriteEpoch` increments atomically on every committed aggregate, event, enrolment, tracked-entity, or metadata write. `AnalyticsQueryController` and `EventAnalyticsController` share a `QueryGovernor`-bounded, write-epoch-keyed LRU response cache so repeated dashboard/visualizer loads serve in O(1) while immediately invalidating on any local write.
   - **Full Local Program Indicator Engine**: Expanded `Evaluator` to support 20 DHIS2 `d2:*` functions, wired `CompiledProgramIndicatorCache`, persisted `source_uid` and `analyticsPeriodBoundaries` in `ProgramIndicatorSyncService` / `AnalyticsDefinitionService`, and upgraded `LocalAnalyticsEvaluator` for on-the-fly `EVENT` and `ENROLLMENT` Program Indicators (including distinct `V{tei_count}` and SQL date bounds) plus monthly -> quarterly/yearly period roll-ups.
   - **Database Indexes (`V144`)**: Added composite indexes across aggregate, event, and tracker tables to keep live queries fast on constrained edge hardware.

2. **Central DHIS2 DataStore Mirroring**:
   - Added `CentralDataStoreSyncService`, wired into startup, post-metadata-sync (`MetadataSyncService`), and read-through pull-on-miss in `AppDataStoreController` (with a 60-second negative cache to prevent repeated central probes for genuinely absent keys).
   - Mirrored namespaces are persisted in `der.app_data_store` so custom DHIS2 apps operate identically offline and on-LAN.
   - Added deterministic SVG fallback icons in `AppStaticHandler` / `AppsController` / `DerAppLauncher` to eliminate 404 icon errors on custom apps.

## Consequences

- Charts, dashboards, maps, and line listings reflect local captures immediately on-edge with zero dependency on Central DHIS2 analytics tables.
- Custom DHIS2 apps that depend on Central `dataStore` namespaces run without modification on DER, provided their metadata exists in Central DHIS2.
