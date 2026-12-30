# Architecture Decision Records

ADRs are small, numbered Markdown files describing architecture decisions. The
template and process are specified in [ADR-0001](0001-record-architecture-decisions.md).

| # | Title | Status |
|---|---|---|
| 0001 | Record architecture decisions | ACCEPTED |
| 0002 | Pin a single DHIS2 patch for the DER baseline | ACCEPTED (with documented deviation) |
| 0003 | Architecture -- Option A, full local DHIS2 instance | SUPERSEDED by ADR-0004 |
| 0004 | Hybrid architecture -- DER emulates DHIS2 at the edge; client reuses the DHIS2 Application Platform | ACCEPTED |
| 0005 | Hosting custom DHIS2 apps on the DER edge | PROPOSED (decision deferred to Phase 05) |
| 0042 | P2P conflict merge protocol (edge-side LWW / COMMUTATIVE / MANUAL) | DRAFT |
| 0043 | Policy-driven workflows and multi-protocol domain handovers | ACCEPTED |
| 0044 | Real-time on-edge analytics and central DataStore mirroring | ACCEPTED |

> ADRs 0006..0041 exist as individual files in this directory; see the directory listing for the complete set.
