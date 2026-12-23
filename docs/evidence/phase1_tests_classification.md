# DER Phase 1 -- `tests/` Tree Classification

Scope: every file tracked under `tests/`. Target layout per plan section 4 and section 13.

## Content audit

All 11 tracked files are **Markdown specifications**, not JUnit / Python / shell test code. The actual test harnesses live in:

- `server/src/test/java/ug/ac/mak/der/nfr/` -- 12 Java test classes (per `phase1_server_packages_matrix.md`).
- `server/src/test/java/...` -- the 2 913 other server tests.
- `admin-ui/src/**/*.test.tsx` -- 97 vitest files.
- `client/src/**/*.test.tsx` -- 62 vitest files.

So `tests/` is a *specification* folder, not an executable-test folder.

| Path | Content | Executable target | Disposition | Target |
|---|---|---|---|---|
| `tests/README.md` | Umbrella index of acceptance / experiment tests | n/a | **MOVE** | `docs/specifications/nfr/README.md` |
| `tests/compatibility/README.md` | Compatibility suite doc | `server/src/test/java/.../dhis2*` + emulator tests | **MOVE** | `docs/specifications/nfr/compatibility.md` |
| `tests/concurrency/README.md` | Concurrency suite doc | `server/src/test/java/.../nfr/*` | **MOVE** | `docs/specifications/nfr/concurrency.md` |
| `tests/performance/README.md` | Performance suite doc | `server/src/test/java/.../nfr/*` (if present) | **MOVE** | `docs/specifications/nfr/performance.md` |
| `tests/recovery/README.md` | Recovery suite doc | `server/src/test/java/.../workflows/backup/*`, `.../scheduler/*` | **MOVE** | `docs/specifications/nfr/recovery.md` |
| `tests/security/README.md` | Security suite index | `server/src/test/java/.../security/*` (31 tests) | **MOVE** | `docs/specifications/nfr/security.md` |
| `tests/security/nfr-05-forbidden-access-matrix.md` | NFR-05 spec | `server/src/test/java/.../security/FixMe` (verify matrix test exists) | **MOVE** | `docs/specifications/nfr/nfr-05-forbidden-access-matrix.md` |
| `tests/security/nfr-07-two-client-local-retrieval.md` | NFR-07 spec | Verify test owner | **MOVE** | `docs/specifications/nfr/nfr-07-two-client-local-retrieval.md` |
| `tests/security/nfr-14-offline-credential-freshness.md` | NFR-14 spec | Verify test owner | **MOVE** | `docs/specifications/nfr/nfr-14-offline-credential-freshness.md` |
| `tests/security/nfr-30-storage-fault-injection.md` | NFR-30 spec | `server/src/test/java/.../nfr/Nfr30StorageFaultInjectionScenarioTest.java` (named match) | **MOVE** | `docs/specifications/nfr/nfr-30-storage-fault-injection.md` |
| `tests/security/nfr-31-synthetic-data.md` | NFR-31 spec | Verify test owner | **MOVE** | `docs/specifications/nfr/nfr-31-synthetic-data.md` |

## Revised plan-section 4 interpretation

Plan section 4 lists `tests/` for *"cross-component tests; unit tests stay with source"*. That intent is sound. However, at this snapshot `tests/` holds specifications, not cross-component test code. Three paths forward:

1. **Treat `tests/` as the cross-component test home**. Then the specs move out (per the table above), and `tests/` is populated with executable cross-component scenarios in a later phase (plan section 13 research scenarios -- reconnect, interrupted sync, concurrent edits, replay). **Recommended** -- this matches section 13 and leaves room for proper cross-component tests.
2. **Treat `tests/` as spec-only**. Keep the folder as-is and rename to `docs/specifications/nfr/` wholesale (less honest -- `docs/` is the authoritative docs tree per section 9).
3. **Fold spec + harness together** by moving the Markdown into `server/src/test/java/.../nfr/` as classpath resources. Diverges from section 9 which asks for one authoritative manual with supporting specs.

## Phase 2 action

- **MOVE** all 11 files to `docs/specifications/nfr/`.
- **KEEP** the empty `tests/` + subdirectory shells with a `README.md` stub pointing at section 13 scenarios and at `docs/specifications/nfr/`, OR delete `tests/` entirely and re-create it when the first cross-component scenario lands.

Plan section 4 note "Do not create empty directories or add nesting solely for symmetry" favours **deleting `tests/` for now** and re-creating when the first scenario lands.

## Verification of claimed test-code mapping

The following NFR spec-to-test mappings are *claimed* by filename similarity; each requires a grep before Phase 2 confirms the disposition.

| Spec | Likely test owner | Verification command |
|---|---|---|
| nfr-05 | `security/*` | `rg -l 'nfr[-_]?05\|forbidden.?access.?matrix' server/src/test` |
| nfr-07 | `security/*` | `rg -l 'nfr[-_]?07\|two.?client.?local' server/src/test` |
| nfr-14 | `security/*` | `rg -l 'nfr[-_]?14\|credential.?freshness' server/src/test` |
| nfr-30 | `nfr/Nfr30StorageFaultInjectionScenarioTest.java` | `test -f server/src/test/java/ug/ac/mak/der/nfr/Nfr30StorageFaultInjectionScenarioTest.java` (✅ exists per earlier run output) |
| nfr-31 | `nfr/*` | `rg -l 'nfr[-_]?31\|synthetic.?data' server/src/test` |

Phase 2 will run these greps and add the real test-owner path to the moved specs' frontmatter.

## Approval items for this artefact

- [ ] `tests/` empties entirely; the 11 Markdown specs move to `docs/specifications/nfr/`.
- [ ] The empty `tests/` tree is **deleted**; cross-component executable tests land in a re-created `tests/` only when the first scenario is written.
- [ ] Each moved NFR spec acquires a verified test-owner path in its frontmatter during Phase 2.
