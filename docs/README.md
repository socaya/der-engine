# DER Documentation

Authoritative documentation tree for the DER prototype. Start with the single manual, then drill into the supporting specs, matrices, ADRs and evidence by chapter.

**Canonical manual**: [`DER_System_Documentation.md`](DER_System_Documentation.md) -- 22 chapters spanning introduction, requirements, architecture, per-domain detail, API contracts, build, deployment, testing, troubleshooting, traceability.

---

## Fast pointers

| Looking for | Go to |
|---|---|
| **What does DER do?** | `DER_System_Documentation.md` section 1 + the [root README](../README.md) |
| **Where does feature X live?** | `DER_System_Documentation.md` section 4 (feature -> source index) |
| **Can I use FR or NFR N?** | [`requirements/functional-requirements.md`](requirements/functional-requirements.md) + [`requirements/non-functional-requirements.md`](requirements/non-functional-requirements.md) + [`requirements/traceability-matrix.csv`](requirements/traceability-matrix.csv) |
| **What's the architecture decision log?** | [`architecture/decisions/`](architecture/decisions/) -- 42 ADRs |
| **Why is the tree shaped this way?** | [`plan.md`](plan.md) + [`evidence/phase1_*.md`](evidence/) |
| **How do I build + run locally?** | `DER_System_Documentation.md` section 18 + [root README](../README.md#quick-start) |
| **UI screen specs** | [`ui/`](ui/) + [`ui/screens/`](ui/screens/) |
| **NFR scenario specs** | [`specifications/nfr/`](specifications/nfr/) |
| **Release notes** | [`releases/`](releases/) -- current cycle at top, older under [`releases/archive/`](releases/archive/) |

## Tree

```
docs/
├── DER_System_Documentation.md       # Canonical manual (22 chapters)
├── plan.md                           # Restructuring plan (historical, preserved per plan section 16)
├── README.md                         # This file
│
├── DER_Admin_UI_UX_Audit_2026-12-18.md   # UX audit (fed section 14 of the manual)
├── DER_Implementation_Gaps_2026-12-21.md # Engine gap plan -- 9 gaps closed in PR #1
├── dhis2-apps-req.md                     # DHIS2-app integration spec (feeds section 10)
│
├── analytics/                        # Analytics specs -> section 13
├── apps/                             # Per-DER-app specs (data-entry, capture, analytics, visualiser)
├── architecture/                     # Architecture + ADRs -> section 3
│   └── decisions/                    # 42 ADRs -- historical decision log
├── delivery/                         # Milestone + release methodology -> section 22
├── evaluation/                       # Research protocol + evidence
│   ├── phase-08-methodology.md
│   ├── TEST_CREDENTIALS.md
│   └── evidence/                     # Per-phase / per-commit evidence from scripts/run_all_checks.sh
├── evidence/                         # Restructuring evidence
│   ├── phase0_baseline.md            # Baseline toolchain + test state
│   ├── phase1_top_level_matrix.md    # 16 root dirs -> disposition
│   ├── phase1_server_packages_matrix.md
│   ├── phase1_controllers_matrix.md  # 89 controllers -> target domain
│   ├── phase1_frontend_matrix.md
│   ├── phase1_database_scripts_docs_matrix.md
│   ├── phase1_api_clients_overlap.md
│   ├── phase1_tests_classification.md
│   ├── phase1_investigate_resolutions.md
│   └── phase1_summary.md
├── figures/                          # Diagrams and screenshots (was docs/media/)
├── hardware/                         # Hardware/profile notes -> section 11
├── interfaces/                       # API contracts (OpenAPI, request/response examples) -> section 17
├── operations/                       # Install / monitor / backup / recovery / upgrade -> section 14 + section 18
├── pilot/                            # Research-pilot artefact
│   └── General_Hospital_Clinical_Metadata_DHIS2_2_41_to_2_44/
├── project/                          # Repo-process notes
├── proposal/                         # Original academic proposal
├── releases/                         # Release notes
│   ├── der-2.3.*.md                  # Current major cycle (121 notes)
│   └── archive/                      # Older notes sharded (207 notes)
├── requirements/                     # FR/NFR registers -> section 2
├── roadmap/                          # Planned future work
├── security/                         # Threat model + policies -> section 12
├── site/                             # Per-site notes
├── specifications/
│   └── nfr/                          # NFR scenario specs (was tests/*)
├── status/                           # Historical status snapshots
├── ui/                               # Screen register + per-screen specs -> section 14, section 15
│   └── screens/                      # 55 screen briefs
└── verification/                     # Test methodology + compatibility
    └── compatibility/                # DHIS2 compat verification notes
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
- `plan.md` + `evidence/phase1_*.md` are the provenance for the restructure. Preserve.

## Source precedence

(Preserved from the previous `README.md`.)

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

At time of writing: the system is `implemented` + `verified` on `main` for the 2 925 server tests + 1 758 admin-UI tests + 678 client tests; pilot `release` evidence is the responsibility of Phase 8 per [`plan.md`](plan.md) section 12.
