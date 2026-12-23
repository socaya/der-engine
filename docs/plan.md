# DER Engine -- Repository Restructuring Plan

**Repository:** https://github.com/socaya/der-engine  
**Project:** DHIS2 Edge Runtime (DER), MSc DCSE, Makerere University  
**Status:** Proposed implementation plan; no migration performed  
**Scope:** Source organisation, maintainability, documentation and regression verification

## 1. Purpose and constraints

Restructure DER into a coherent, manually maintainable research artefact. A developer must be able to locate a feature, understand its entry point, follow its execution and persistence, reproduce a defect, modify the implementation and verify the correction without AI assistance. Prefer ordinary Java, Spring and TypeScript conventions over speculative frameworks, excessive wrappers or generated-looking boilerplate. Preserve actual behaviour and acknowledge existing limitations. Do not conceal AI assistance or alter authorship records; follow university disclosure requirements.

The research scope remains conflict-aware offline-first distributed workflows, including aggregate, Event and Tracker data, WAN-partitioned/LAN-intact operation and edge-server-down/P2P-only operation. Do not expand the research scope merely because additional product capabilities exist.

## 2. Repository and release strategy

Keep the existing repository. A new repository would fragment issues, history, releases and academic provenance. Use a dedicated branch, small reviewable commits and a pull request. Freeze unrelated feature changes during migration or coordinate them explicitly. Never force-push main or rewrite published history.

```bash
git fetch origin --tags
git switch main
git pull --ff-only origin main
git status --short
git rev-parse HEAD
# Stop if the working tree is dirty or the tag already exists.
git tag -a pre-restructure-baseline -m 'DER baseline before structural refactoring'
git switch -c refactor/der-engine-structure
# After explicit approval to publish:
git push origin pre-restructure-baseline
git push -u origin refactor/der-engine-structure
```

Record the actual commit, release, toolchain, DHIS2 reference version, dependency locks, build commands, API contracts, migration checksums and test outcomes. Do not assume main is the correct baseline if an active feature branch contains required functionality; reconcile it first. Keep the existing versioning convention; select the next release tag only after approval. Use an annotated release tag and publish reproducible artefacts after acceptance. Roll back a merged change with a reviewed revert, not history rewriting; database recovery requires a separate tested procedure.

## 3. Preliminary audit and evidence

The previous inspection of the main tree found 3,161 entries, 905 Java files across the repository, about 560 Markdown files and 14 visible top-level directories. These are snapshot counts, not current verified metrics. The server had roughly 30 Java package domains, including 91 files in web, 131 in analytics, and separate workflow and workflows packages. Documentation claims about releases, tests and coverage were inconsistent across files. The following are confirmed structural hotspots from that inspection; complexity, duplication and dead-code status require measurement.

| Hotspot | Approximate size | Required investigation |
|---|---:|---|
| apps/data-entry/src/index.tsx | 297 KB | Split aggregate form, selection, validation, completion, persistence and UI state |
| admin-ui/src/screens/CapabilityScreens.tsx | 246 KB | Separate actual administrative features |
| client/src/screens/Help.tsx | 156 KB | Remove duplicated manual content; retain useful contextual help |
| admin-ui/src/api/edgeApi.ts | 148 KB | Domain API modules with shared transport |
| apps/capture/src/features/event/EventSheetPage.tsx | 119 KB | Separate event form, rules, persistence and navigation |
| AnalyticsEngineController.java | 113 KB | Move query and business logic out of HTTP adapter |
| DataModuleController.java | 100 KB | Separate aggregate/Event/Tracker responsibilities and SQL access |
| CaptureWorkflowController.java | 58 KB | Separate capture API and workflow orchestration |
| CaptureFormService.java | 52 KB | Identify form assembly, metadata and validation responsibilities |
| ProgramRuleEvaluator.java | 48 KB | Verify supported actions, expression semantics and unsupported behaviour |

Before moves, generate an inventory of every tracked source, test, migration, script, documentation file and build configuration. For each record capture path, owning feature, entry points, dependencies, callers, tests, proposed destination, disposition, rationale and verification status. Inspect dynamic loading, reflection, Spring scanning, resource paths, application manifests, service workers, Gradle assets, CI and shell references. Use git grep, Maven dependency reports, TypeScript compiler, existing linters and dependency analysis. Measure baseline line counts, complexity, duplication, cycles, test coverage and build time; do not invent results. Classify each item KEEP, MOVE, SPLIT, MERGE, ARCHIVE, REMOVE or INVESTIGATE. No deletion without evidence of non-use and regression checks.

## 4. Target repository layout

```text
der-engine/
  README.md
  LICENSE
  .gitignore
  .github/
  server/
    pom.xml
    admin-ui/
    src/main/java/ug/ac/mak/der/
    src/main/resources/
    src/test/java/ug/ac/mak/der/
  client/
    runtime/
    apps/
      data-entry/
      capture/
      workflow-capture/
      analytics/
    sdk/
    mobile/
      android/
      capacitor/
  agent/
  deployment/
    install/
    packages/
    config/
    scripts/
  tests/
  docs/
    DER_System_Documentation.md
    figures/
    specifications/
    evidence/
```

Six visible principal directories are a design target, not a quota. Keep root build wrappers or workspace manifests where tooling requires them. The administration UI belongs to the server component but remains a separately built frontend; verify how its assets are served and packaged. The agent remains separate only if its independent deployment lifecycle is confirmed. Do not create empty directories or add nesting solely for symmetry. Keep small feature packages flat. Use consistent singular domain names and avoid catch-all folders.

| Current root | Proposed destination / treatment |
|---|---|
| server | server; retain Maven module and resources |
| admin-ui | server/admin-ui |
| client | client/runtime; move only after checking workspace references |
| apps | client/apps; app-sdk to client/sdk |
| android | client/mobile/android |
| android-capacitor | client/mobile/capacitor; assess overlap before retiring either |
| agents | agent; preserve agent module build and deployment contracts |
| database | server resources for server-owned schema; operational SQL to deployment as appropriate |
| deployment | deployment |
| packaging | deployment/packages |
| scripts | deployment/scripts or owning component for development-specific scripts |
| tests | tests for cross-component tests; unit tests stay with source |
| docs | docs, consolidated |
| DER_Full_System_Documentation | merge unique content and manifest into docs; remove redundant wrapper after verification |

## 5. Server architecture and package ownership

```text
ug.ac.mak.der/
  DerApplication.java
  metadata/
  data/
    aggregate/
    event/
    tracker/
  validation/
  workflow/
  sync/
  integration/dhis2/
  security/
  network/
  analytics/
  management/
  common/
```

Use a modular monolith, not new microservices. Keep controllers, services, repositories and models together in the feature package unless actual complexity warrants further nesting. Names below are proposed responsibilities, not claims that classes already exist.

### 5.1 Metadata

Metadata is independent of transactional data. Own organisation units, categories/options/COCs/AOCs, data elements, option sets, datasets, programs/stages, tracked entity types/attributes, relationship types, indicators, validation and program rule definitions, metadata import, dependencies, versioning and availability. Suggested subdivisions: organisation, category, dataelement, dataset, program, indicator; introduce only where populated. Metadata must not depend on transactional data services. Preserve UIDs, relationships, version pins and import ordering. Separate remote fetching (integration) from local metadata lifecycle.

### 5.2 Data

Aggregate owns data values, periods, dataset completion and approval where applicable. Event owns standalone event capture, status and values. Tracker owns tracked entities, enrollment, program events and relationships; subdivide into entity, enrollment, event and relationship only where needed. Share event primitives without duplicating persistence or bypassing Tracker-specific invariants. Preserve organisation-unit, period, COC/AOC, program-stage and identity semantics. Keep transaction boundaries explicit and repository SQL close to the owning feature.

### 5.3 Validation

Own aggregate validation and program rule evaluation. Definitions remain in metadata; workflow-specific transition rules remain in workflow. Separate expression evaluation from action execution when warranted. Document supported operators, actions, context, error handling and unsupported expressions. Do not silently treat unsupported expressions as successful validation. Preserve baseline behaviour during structural moves; separately approve any semantic correction. Test numeric comparisons, pair rules, mandatory fields, warnings/errors, assignment, visibility and supported cross-stage/program behaviour against the pinned reference.

### 5.4 Workflow

Merge workflow and workflows by responsibility, not filename similarity. Own definitions, execution state, transitions, dependencies and workflow-specific constraints. Keep clinical/business decisions separate from generic orchestration. Document state transitions, failure handling, retry and idempotency; do not claim support for loops, compensation or branching unless implemented and tested.

### 5.5 Synchronisation

Own operation journal, change exchange, conflict detection, resolution and reconciliation. Subdivide journal, conflict, reconciliation and transport only as necessary. Distinguish network transport from sync protocol. Document ordering, identities, versions, acknowledgements, retry, deduplication, atomicity, recovery and conflict policies. Test interrupted transfers, duplicate messages, concurrent edits, replay, restart and unresolved conflicts. Preserve operation journal compatibility.

### 5.6 Integration, network and security

Integration/dhis2 owns upstream API clients, compatibility mapping and emulator where verified. Keep emulator clearly identified and prevent accidental production use. Network owns discovery, connectivity and peer communication. Security owns authentication, authorization, audit and relevant compliance controls. Preserve access restrictions during offline operation, peer exchange and reconnect. Never log credentials, tokens or patient records. Verify trust boundaries and device identity.

### 5.7 Analytics, management and common

Analytics owns query planning, aggregation and reporting; isolate HTTP handling from query construction and execution. Management owns device/fleet/hardware administration, app management, scheduling, monitoring and operational configuration; messaging belongs to its actual owner. Common contains only genuinely shared configuration, exceptions and utilities, not domain logic. Avoid introducing generic base services or interfaces without multiple justified implementations.

### 5.8 Existing package migration matrix

| Existing package | Target ownership |
|---|---|
| approval | data/aggregate, subject to actual approval scope |
| attribution, orgunit, metadata | metadata, except transactional attribution logic |
| rules | validation or workflow according to rule purpose |
| workflow, workflows | workflow; capture persistence to data if appropriate |
| dhis2, dhis2emulator | integration/dhis2 |
| sync | sync |
| security, compliance | security |
| network | network |
| device, fleet, hardware | management/devices |
| apps | management/applications |
| scheduler, messaging | management or owning domain |
| observability, ops | management/monitoring or deployment |
| analytics | analytics |
| locale | common/config or owning feature |
| build, packaging | build configuration or deployment; retain runtime classes if required |
| util | owning feature or common |
| testing | test sources unless a justified runtime test facility |
| web | controllers distributed to owning domains |

This is a package-level map. Produce and approve a complete class-level map before execution. Do not move a class solely because its name matches a target package.

## 6. Dependency and implementation rules

Metadata exposes read contracts to data and validation. Data owns persistence and consumes metadata/validation contracts. Validation must not call back into data write services; pass required context or use narrowly scoped read contracts. Workflow orchestrates domain operations. Sync invokes domain services for applying changes and records changes through explicit contracts; avoid data-to-sync-to-data cycles by using a narrow journal port or transactional event boundary. Integration and network supply transport capabilities; security applies consistently across entry points. Analytics uses documented read interfaces or justified read models. Common must not depend on feature packages. Enforce no cycles between principal domains with architecture tests. Record any justified exception and removal plan.

Controllers handle HTTP mapping, input validation, authorization integration and response translation. Services implement domain behaviour; repositories handle persistence. Preserve endpoint URLs, status codes, JSON contracts, transaction semantics and error responses. Do not introduce an interface for every class. Extract only cohesive behaviour with tests. Avoid broad Map<String,Object> contracts internally where a stable typed model is appropriate; preserve external JSON compatibility. Parameterize SQL and verify dynamic identifiers against allowlists. Use existing dependency injection and avoid service locators.

## 7. Client and administration restructuring

Client runtime owns local storage, connectivity, synchronization, security, metadata, data and workflow coordination. Applications own their user-facing features. Capture should group Event and Tracker features separately with genuinely shared form components. Data Entry should group aggregate selection, forms, validation, completion and data access. Workflow Capture owns workflow interaction; Analytics owns reporting interaction. SDK owns stable shared application contracts. Mobile wrappers own platform integration, permissions, lifecycle and native transport; audit Android variants before consolidation.

Administration UI belongs under server/admin-ui. Organise by metadata, data, workflow, sync, devices, applications, security, monitoring and settings, with shared UI/transport only where justified. Split CapabilityScreens, EACoreScreens, Network and edgeApi by feature. Keep route definitions discoverable, domain API functions near their feature, and shared HTTP transport responsible for auth, error handling and request configuration. Avoid duplicated API clients between applications where SDK contracts suffice. Preserve routes, permissions, offline caches, service-worker scope, asset paths and user-visible behaviour. Update workspace paths, package locks, build scripts, CI, Maven asset integration and mobile packaging together. Do not commit generated dist output unless an explicit distribution requirement is documented.

## 8. Database and deployment

Keep server-owned Flyway migrations in their configured resource path. Never rename, renumber, edit or reorder applied migrations for cosmetic reasons. Preserve schema names, constraints, indexes, IDs and journal semantics. Any schema correction requires a new migration, separate review, backup and upgrade test. Test fresh install and upgrade from baseline on disposable databases; verify migration checksums and representative data. Document recovery and rollback limitations.

Consolidate install, packaging, configuration and operational scripts under deployment. Keep development scripts with their owner. Verify systemd units, environment variables, filesystem permissions, paths, ports, service names, package contents, backup/restore and upgrade procedures. Provide example configuration without secrets. Maintain supported installation methods until retirement is approved. Pin reproducible toolchain and dependency versions; document exact commands after testing them.

## 9. Single authoritative documentation

Use docs/DER_System_Documentation.md as the canonical human-readable manual. Root README is a concise introduction, quick start and link. Keep diagrams, machine-readable OpenAPI/schema files, traceability matrices, test evidence and essential decision records as supporting resources, not competing manuals. Preserve historical ADR rationale and dates in the consolidated manual or linked archival records where exact provenance is required. Git history is not a substitute for preserving currently necessary instructions.

Manual outline:

1. Introduction, research objectives, scope and limitations
2. Functional and non-functional requirements, stable IDs
3. Architecture, deployment topology, component boundaries and decisions
4. Repository map and feature-to-source index
5. Metadata management and versioning
6. Aggregate, Event and Tracker data management
7. Validation and program rules
8. Distributed workflow execution and state model
9. Synchronisation, conflict classification and reconciliation
10. DHIS2 integration and compatibility matrix
11. Network, WAN/LAN and P2P failure scenarios
12. Security, access control and audit
13. Analytics and reporting
14. Server administration
15. Client runtime, applications, SDK and mobile
16. Database design, ERD and migrations
17. API contracts and examples
18. Build, installation, configuration and deployment
19. Developer guide, coding conventions and feature changes
20. Testing, research methodology and reproducibility
21. Troubleshooting, recovery and manual maintenance
22. Requirements traceability, known limitations and release evidence

Inventory all existing Markdown files. For each record unique content, destination chapter, factual verification source, links, disposition and reviewer. Reconcile inconsistent versions, counts and feature claims against source and test evidence. Distinguish implemented, verified, partial, planned and excluded. Preserve requirements IDs and decision rationale. Replace duplicated manuals with canonical links only where external links require continuity. Validate internal links and diagrams. Generate JavaDoc and API documentation from source/specifications during builds rather than committing redundant generated pages. Retain required license and third-party notices.

## 10. Source documentation and coding standards

Add package-info.java to meaningful Java packages describing ownership, public entry points, dependencies and invariants. Add JavaDoc to public classes, interfaces and significant public methods, including parameters, return values, exceptions, side effects, transaction boundaries, concurrency and limitations where relevant. Use TSDoc for exported TypeScript contracts and non-obvious behaviour. Explain why, not obvious syntax. Remove stale release-history comments, unverified percentages, contradictory claims, AI conversation remnants and redundant narrative comments. Preserve copyright and attribution. Use conventional names, small cohesive functions, explicit error handling and consistent formatting. No placeholder implementations, fabricated tests or speculative abstractions.

Review Java classes above 500 lines, methods above 60 lines, React components above 400 lines and cyclomatic complexity above 10; treat 15 as a strong review trigger, not a mechanical mandate. Exceptions require rationale. Measure rather than claim coverage. Proposed targets for core research logic: 85% line and 80% branch coverage, with explicit tests for critical failure cases; adjust only with documented justification. Require no new lint/compiler errors, no new dependency cycles and no unexplained regression in baseline tests.

## 11. Manual maintenance and feature traceability

For each feature document: requirement ID, UI route, API endpoint, controller, service, repository, tables, metadata dependencies, sync/journal behaviour, authorization, test classes, common failure symptoms and debugging commands. Use actual paths after migration.

| Feature | Proposed source owner | Verification focus |
|---|---|---|
| Metadata import | metadata + integration/dhis2 | dependencies, versions, missing references |
| Aggregate capture | data/aggregate + client/apps/data-entry | period, COC/AOC, completion |
| Event capture | data/event + client/apps/capture | status, values, rules |
| Tracker | data/tracker + client/apps/capture | identity, enrollment, relationships |
| Rule execution | validation | supported actions and failure semantics |
| Workflow execution | workflow | state transitions and dependencies |
| Conflict handling | sync | concurrent updates, policy and audit |
| P2P exchange | network + sync + client/runtime | authentication, replay and recovery |
| Analytics | analytics + client/apps/analytics | query correctness and access |
| Administration | management + server/admin-ui | permissions and configuration |

Manual debugging procedure: reproduce using a synthetic dataset; identify route and request in browser developer tools; locate endpoint using git grep; follow controller to service and repository; inspect sanitized logs and correlation IDs; query a disposable database read-only; inspect journal and metadata version; write a failing regression test; correct the smallest owning component; rerun targeted and full tests; update manual and traceability. Document IDE breakpoints, local startup, log locations, safe SQL examples, common error codes and recovery procedures using verified commands. Never use live patient data for research debugging.

## 12. Implementation phases and gates

| Phase | Work | Exit gate |
|---|---|---|
| 0 | Baseline, branch, tag, toolchain and build | Baseline evidence recorded; failures explicitly listed |
| 1 | Full source/docs inventory, dependency graph, migration matrix | Every tracked item classified; target map approved |
| 2 | Move root components and update build paths | All affected components build; packaging paths verified |
| 3 | Separate metadata, data and validation; distribute controllers | API/schema compatibility and domain tests pass |
| 4 | Consolidate workflow, sync, integration, network and security | Offline, conflict, recovery and authorization tests pass |
| 5 | Simplify analytics, management and common | No new cycles; query and management regression tests pass |
| 6 | Decompose client apps and administration UI | Build, routes, capture and offline behaviour verified |
| 7 | JavaDoc, TSDoc, code cleanup and canonical manual | Documentation inventory reconciled; links and docs build |
| 8 | Full regression, deployment and research evaluation | Evidence and limitations recorded; independent review |
| 9 | Pull request, approval, merge and academic release | Clean checkout reproducible; approved release tag |

Use separate commits for mechanical moves and behaviour changes. Example commit sequence: `refactor: relocate server administration UI`, `refactor: consolidate client applications`, `refactor: isolate metadata domain`, `refactor: organize aggregate event and tracker data`, `refactor: consolidate workflow packages`, `docs: consolidate DER system manual`, `test: verify offline and reconciliation regressions`. After each commit run affected build/tests; stop on unexplained failures. Do not squash away useful migration history unless repository policy requires it. Keep the pull request updated with evidence and unresolved issues.

## 13. Verification and research evaluation

Run baseline and post-refactor tests using the same pinned environment and datasets. Verify server Maven build and tests, agent build, all frontend type checks/lint/tests/builds, mobile builds where supported, integration tests, API contract comparisons, fresh/upgrade database tests, packaging and clean installation. Discover actual commands from repository build files before execution; do not assume npm scripts or Maven profiles exist. Record command, commit, environment, exit code, test counts and logs. If dependency downloads or platform tools block tests, report NOT RUN rather than PASS.

Research scenarios must include connected operation; WAN unavailable with LAN intact; edge server unavailable with supported P2P exchange; reconnect and reconciliation; duplicate and out-of-order messages; concurrent edits; interrupted sync; restart and recovery; metadata mismatch; invalid references; authorization failures; aggregate, Event and Tracker operations. Compare against pinned native DHIS2 baseline where the proposal requires it. Preserve synthetic datasets, scenario definitions, metrics, scripts and raw results. Measure workflow completion, time and conflict outcomes according to approved research protocol. Do not claim improved performance or compatibility without evidence.

## 14. Risks and controls

| Risk | Control |
|---|---|
| Broken package scanning or reflection | Search configuration and dynamic references; integration startup tests |
| Broken frontend asset paths | Verify server packaging, routes, mobile and service workers |
| Database incompatibility | Immutable applied migrations; fresh and upgrade tests |
| Changed API or rule semantics | Contract snapshots and targeted regression tests |
| Lost journal operations | Replay, restart, idempotency and reconciliation tests |
| Accidental removal of active code | Caller inventory, runtime checks and review |
| Documentation loss | Per-file consolidation matrix and provenance retention |
| Scope creep | Separate feature fixes and obtain approval |
| Unreproducible academic results | Pin commits, tools, datasets and reference versions |
| Sensitive data exposure | Synthetic fixtures, secret scanning and sanitized logs |

## 15. Final acceptance checklist

- [ ] Existing repository history and baseline tag preserved.
- [ ] All tracked files mapped; no unexplained removals or empty scaffolding.
- [ ] Administration UI under server; client apps and mobile grouped under client.
- [ ] Metadata independent from data; aggregate, Event and Tracker clearly grouped.
- [ ] Workflow duplication and central controller dumping ground resolved by verified ownership.
- [ ] No new principal-domain dependency cycles or unnecessary abstraction layers.
- [ ] Public APIs, permissions, migration checksums and journal semantics preserved.
- [ ] All applicable builds and regression tests pass; exceptions explicitly approved.
- [ ] JavaDoc, TSDoc and package documentation meaningful and current.
- [ ] One authoritative system manual with verified feature index and troubleshooting.
- [ ] Research scenarios, datasets and evaluation evidence reproducible.
- [ ] Independent developer can locate and fix a representative defect using manual and IDE alone.
- [ ] Pull request reviewed and approved before merging; release artefacts verified.

## 16. Execution authority and deliverables

This plan authorizes no destructive operation by itself. Obtain approval for branch publication, deletion of obsolete implementations, behavioural changes, schema changes, merging and release tagging. The implementing engineer should work autonomously within approved structural scope, but stop at ambiguous ownership, failed baseline, data-loss risk or unverified compatibility. Produce a temporary source migration matrix, documentation consolidation matrix, baseline report and regression report under docs/evidence or as review artefacts; consolidate durable findings into the manual. Keep the plan as a historical implementation record or incorporate it into the architecture decision record after completion.

The current plan is based on the earlier repository tree and selected source inspection. It is not a complete class-by-class audit, and no build, tests, repository changes or branch creation have been performed for this deliverable. The proposed paths and thresholds require validation during Phase 0-1. Preserve existing functionality rather than forcing every class into an assumed target.
