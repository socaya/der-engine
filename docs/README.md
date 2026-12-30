# DER Documentation

Authoritative documentation tree for the DER prototype. Start with the single manual, then drill into the supporting specs, matrices, ADRs and evidence by chapter.

**Canonical manual**: [`DER_System_Documentation.md`](DER_System_Documentation.md) -- 22 chapters spanning introduction, requirements, architecture, per-domain detail, API contracts, build, deployment, testing, troubleshooting, traceability.

This folder focuses on **what DER is and how to use it**. Development-cycle planning artefacts (restructuring plan, admin-UI UX audit, engine-gaps plan, simplification progress) live at [`../development/`](../development/) so the documentation browse stays focused on the system itself.

---

## Fast pointers

| Looking for | Go to |
|---|---|
| **What does DER do?** | `DER_System_Documentation.md` section 1 + the [root README](../README.md) |
| **Where does feature X live?** | `DER_System_Documentation.md` section 4 (feature -> source index) |
| **Can I use FR or NFR N?** | [`requirements/functional-requirements.md`](requirements/functional-requirements.md) + [`requirements/non-functional-requirements.md`](requirements/non-functional-requirements.md) + [`verification/traceability-matrix.csv`](verification/traceability-matrix.csv) |
| **What's the architecture decision log?** | [`architecture/decisions/`](architecture/decisions/) -- 44 ADRs (ADR-0001 -> ADR-0044) |
| **DHIS2-compat API behaviour & core apps** | `DER_System_Documentation.md` sections 10 and 17 + [`compat/dhis2-core-apps-review.md`](compat/dhis2-core-apps-review.md) + [`dhis2-apps-req.md`](dhis2-apps-req.md) |
| **Real-time on-edge analytics** | `DER_System_Documentation.md` section 13 + [`analytics/ARCHITECTURE.md`](analytics/ARCHITECTURE.md) + [`analytics/IMPLEMENTATION_INVENTORY.md`](analytics/IMPLEMENTATION_INVENTORY.md) |
| **Policy workflows & multi-protocol handovers** | `DER_System_Documentation.md` section 8 + [`architecture/decisions/0043-policy-driven-workflows-and-multi-protocol-handovers.md`](architecture/decisions/0043-policy-driven-workflows-and-multi-protocol-handovers.md) |
| **DER-native `/edge-api/v1/*`** | `DER_System_Documentation.md` section 17 + [`evidence/phase1_controllers_matrix.md`](evidence/phase1_controllers_matrix.md) (89 controllers mapped) |
| **How do I build + run locally?** | `DER_System_Documentation.md` section 18 + [root README](../README.md#quick-start) |
| **UI screen specs** | [`ui/`](ui/) + [`ui/screens/`](ui/screens/) |
| **NFR scenario specs** | [`specifications/nfr/`](specifications/nfr/) |
| **Release notes** | [`releases/`](releases/) -- current cycle at top, older under [`releases/archive/`](releases/archive/) |
| **Why the repo looks the way it does** | [`../development/`](../development/) |

## Tree

```
docs/
+-- DER_System_Documentation.md       # Canonical manual (22 chapters)
+-- README.md                         # This file
+-- dhis2-apps-req.md                 # DER-APPS-DHIS2-001 (accepted DHIS2-apps requirements)
+-- analytics/                        # Analytics specs
+-- apps/                             # Per-DER-app specs (data-entry, capture, analytics, visualiser)
+-- architecture/                     # Architecture + ADRs
|   `-- decisions/                    # 44 ADRs (ADR-0001..ADR-0044)
+-- compat/                           # DHIS2 API matrix & 24 core apps audit
+-- delivery/                         # Milestone + release methodology
+-- evaluation/                       # Research protocol + per-commit evidence
+-- evidence/                         # Restructuring provenance (phase 0 + phase 1 matrices)
+-- figures/                          # Diagrams and screenshots
+-- hardware/                         # Hardware / profile notes
+-- interfaces/                       # API contracts, OpenAPI, request/response examples
+-- operations/                       # Install / monitor / backup / recovery / upgrade
+-- pilot/                            # Research-pilot artefacts
+-- project/                          # Repo-process notes
+-- proposal/                         # Original academic proposal
+-- releases/                         # Release notes
|   +-- der-2.3.*.md                  # Current major cycle (121 notes)
|   `-- archive/                      # Older notes sharded (207 notes)
+-- requirements/                     # FR/NFR registers + traceability matrix
+-- roadmap/                          # Planned future work
+-- security/                         # Threat model + policies
+-- site/                             # Per-site notes
+-- specifications/
|   `-- nfr/                          # NFR scenario specs
+-- status/                           # Historical status snapshots
+-- ui/                               # Screen register + per-screen specs
|   `-- screens/                      # 55 screen briefs
`-- verification/                     # Test methodology + compatibility
    `-- compatibility/                # DHIS2 compat verification notes
```

## How to use this tree

### As a reader

1. Start at [`DER_System_Documentation.md`](DER_System_Documentation.md).
2. Follow its chapter links when you want depth on a topic.
3. Use the feature -> source index in section 4 to jump straight from a concept (e.g. "tracker async import") to the owning server package + UI screen + spec.

### As a contributor

- New feature -> add to section 4 feature index after shipping.
- New requirement -> entry in `requirements/` + a matching row in `traceability-matrix.csv`.
- New architecture decision -> next-numbered ADR in `architecture/decisions/`.
- New release -> new file in `releases/der-<version>.md`.
- New UI screen -> spec under `ui/screens/` + registration in `ui/`.

### As a researcher

- Run `bash scripts/run_all_checks.sh` to produce new evidence under `evaluation/evidence/<phase>/<commit>/`.
- Preserve synthetic datasets in `pilot/`; never commit live patient data.

## Source precedence

1. Approved academic proposal and any supervisor-approved amendments
2. Confirmed FR / NFR requirements baseline
3. Approved architecture decisions (ADRs)
4. This documentation package
5. Implementation

In a conflict, stop and request a documented decision rather than silently expanding scope.

## Readiness vocabulary

- `specified` -- intended behaviour is documented.
- `implemented` -- code exists.
- `verified` -- evidence-backed tests pass.
- `released` -- a tagged build is packaged.

At time of writing (`2026-12-30`, commit `de83ac86`, Flyway `V146`), the system is `implemented` + `verified` on `main` across Server (`0` Checkstyle violations, `1 243` analytics+emulator and `464` workflow+emulator suites verified on top of the `2 925` full-suite baseline), Admin-UI (`1 767` tests + build), Web Client (`728` tests + `tsc -b && vite build`), and Native Android (all 9 Gradle modules compiled + `:core:sync` unit tests passing); pilot `release` evidence is the responsibility of the Phase 8 research-protocol run.
