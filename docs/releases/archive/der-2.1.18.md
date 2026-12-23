# der-2.1.18 (stable)

**Date:** 2026-10-26
**Previous stable:** `der-2.1.17`

## Headline

Verification-only cut. Bundles browser-level evidence that
der-2.1.17's drift-hub modernisation behaves on the live stack,
and that every prior-release regression (Sync hub + lanes,
TriggerPanel directions, Jobs pager + explore drawer,
Workspace health tiles, OU breadcrumb, big-list pagers, Compat
matrix, DHIS2 hub) remains green. No code changes.

## der-2.1.17 live assertions (all 28 green)

Server identity: v2.1.17 · commit `1ded722` · status
`starter-ready` · dirty=false.

### Drift hub

| Check                                    | Observed                                                        |
|------------------------------------------|-----------------------------------------------------------------|
| Hero title                               | `Metadata drift`                                                |
| Status chip                              | `In sync`                                                       |
| Primary action                           | `Recompute drift`                                               |
| Stat labels                              | status · added · removed · modified · entities · snapshot to    |
| Directional lane text                    | contains `Central -> DER`, `Metadata mirror fidelity`, `one-way` |
| Related tiles                            | Metadata browser · Metadata sync · Sync history                 |

### Workspace health

| Tile / chip                 | Value                      | Tone      |
|-----------------------------|----------------------------|-----------|
| DER status KPI              | `Live`                     | success   |
| Local database KPI          | `Operational`              | success   |
| Hero chip                   | `All systems operational`  | success   |

### Sync hub + sub-pages

| Check                              | Observed                                                 |
|------------------------------------|----------------------------------------------------------|
| Hub hero                           | `Sync`                                                   |
| Stat labels                        | worker · backlog · last sync · last duration · reliability (24h) · last tick |
| Tile grid                          | Jobs · History · Queues · Conflicts · Worker health · Metadata sync · Data exchange · Schedule · Metadata drift |
| Lane gaps                          | 14 px, 14 px (no overlap)                                |
| `/sync/metadata` related tiles     | Metadata browser · Metadata drift                        |
| `/sync/data` related tiles         | Queues · Conflicts · Sync history                        |
| Jobs pager                         | `1-50 of 200` · Page 1 of 4                              |
| Jobs drawer `EXPLORE PAYLOAD`      | present                                                  |

### Other regressions

| Check                              | Observed                                                   |
|------------------------------------|------------------------------------------------------------|
| OU breadcrumb                      | `Mauritius › Plaines Wilhems › Town of Quatre Bornes - Ward 4 › A&A Medcare Medical Centre/Clinic` (no raw UID) |
| `/dhis2/metadata` pager            | [x]                                                          |
| `/provisioning/users` pager        | [x]                                                          |
| `/sync/history` pager              | [x]                                                          |
| `/audit/events` pager              | [x]                                                          |
| `/compat/history` pager            | [x]                                                          |
| `/dhis2/program-rules` pager       | [x]                                                          |
| Compat matrix                      | 4 rows, no `[object Object]`                               |
| DHIS2 hub                          | `DHIS2` · Overview · Organisation unit · Compatibility · Metadata |

Evidence: `docs/evaluation/evidence/alpha.35-der-2.1.17/V2117V-drift.png`
+ `V2117-drift.png`.
