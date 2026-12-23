# Development Artefacts

Historical / provenance-only material from the design + restructuring + gap-closure development cycles. Kept in-repo so the research-prototype story is reproducible, but **out of `docs/`** so the system documentation browse stays focused on DER itself and its API contracts.

If you are reading DER to understand what it does, use [`../docs/DER_System_Documentation.md`](../docs/DER_System_Documentation.md). If you are reading it to understand **how it got to its current shape**, this folder is the record.

---

## Contents

| File | What it is | Outcome |
|---|---|---|
| [`restructuring-plan.md`](restructuring-plan.md) | 16-section plan that drove the repository restructuring (phases 0-3 + 7) | Executed and merged via PR #2 (commit `30a93e69`). Baseline tag `pre-restructure-baseline` -> `eb777feb` preserved as revert point. |
| [`admin-ui-ux-audit.md`](admin-ui-ux-audit.md) | UX audit of the admin UI identifying gaps and complex surfaces for non-technical users | Shipped as the Phase A + Phase B simplification work. |
| [`admin-ui-simplification-progress.md`](admin-ui-simplification-progress.md) | Progress tracker for the admin UI simplification work | Superseded by the audit outcomes; kept for provenance. |
| [`engine-gaps-plan.md`](engine-gaps-plan.md) | 9-gap plan for the DER engine (combined-payload tracker import, enrolment retrieval, relationship retrieval, async tracker import, tracker deletion, aggregate deletion, auto CREATEEVENT, program-rule action coverage, aggregate validation expression coverage) | Executed and merged via PR #1 as commits `40af2fa1..23881de9`. Every gap closed. |

## Related in-tree provenance

Three other evidence trees are under `../docs/` because they are **referenced from the manual** -- moving them out would break the authoritative documentation's cross-links:

- [`../docs/evidence/phase0_baseline.md`](../docs/evidence/phase0_baseline.md) -- test + toolchain baseline before the restructure.
- [`../docs/evidence/phase1_*.md`](../docs/evidence/) -- 9 Phase-1 migration matrices classifying every tracked file.
- [`../docs/architecture/decisions/`](../docs/architecture/decisions/) -- 42 ADRs (long-term decision log).

## Policy

Per `DER-ENG-001 section 0`, AI-era planning and instruction files (`*Claude*`, `*CLAUDE*`) are `.gitignore`-covered and never land in the committed tree. The files in this folder are **human-authored planning artefacts** from the research cycle. They do not drive runtime behaviour and are not part of the maintained documentation set; preserve them unchanged as historical record.
