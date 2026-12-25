import { useEffect, useState } from 'react';

import { Panel, fmtAgo } from '../shared';
import { ErrorBlock, LoadingBlock } from '../../components/ScreenStates';

/**
 * ADR-0042 Phase E -- admin override surface for the merge-policy table.
 *
 * <p>Lists every entity type known to the dispatcher with its current
 * merge class. The operator picks a new class in-row and clicks Save;
 * the server emits a MERGE_POLICY_CHANGED audit event so the override
 * history is traceable.</p>
 *
 * <p>The "appliesFilter" column is read-only in this first slice --
 * editing it would need a JSON editor + validation surface; that
 * lands separately when a pilot asks for per-dataElement overrides.</p>
 */
export type MergeClass = 'LWW' | 'COMMUTATIVE' | 'MANUAL';

export interface MergePolicyRow {
  readonly entityType: string;
  readonly mergeClass: MergeClass;
  readonly appliesFilter: Record<string, unknown>;
  readonly updatedAt: string;
  readonly updatedBy: string | null;
}

const ENDPOINT = '/edge-api/v1/sync/merge-policy';

async function listPolicies(): Promise<MergePolicyRow[]> {
  const resp = await fetch(ENDPOINT, {
    credentials: 'include',
    headers: { Accept: 'application/json' },
  });
  if (!resp.ok) {
    throw new Error(`GET ${ENDPOINT} -> HTTP ${resp.status}`);
  }
  return (await resp.json()) as MergePolicyRow[];
}

async function savePolicy(entityType: string, mergeClass: MergeClass): Promise<MergePolicyRow> {
  const resp = await fetch(`${ENDPOINT}/${encodeURIComponent(entityType)}`, {
    method: 'PUT',
    credentials: 'include',
    headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
    body: JSON.stringify({ mergeClass }),
  });
  if (!resp.ok) {
    throw new Error(`PUT ${ENDPOINT}/${entityType} -> HTTP ${resp.status}`);
  }
  return (await resp.json()) as MergePolicyRow;
}

export function MergePolicyScreen(): JSX.Element {
  const [rows, setRows] = useState<MergePolicyRow[] | null>(null);
  const [err, setErr] = useState<string | null>(null);
  const [savingFor, setSavingFor] = useState<string | null>(null);
  const [pending, setPending] = useState<Record<string, MergeClass>>({});

  useEffect(() => {
    let cancelled = false;
    listPolicies()
      .then((r) => { if (!cancelled) setRows(r); })
      .catch((e: Error) => { if (!cancelled) setErr(e.message); });
    return () => { cancelled = true; };
  }, []);

  async function save(entityType: string): Promise<void> {
    const nextClass = pending[entityType];
    if (!nextClass) return;
    setSavingFor(entityType);
    try {
      const updated = await savePolicy(entityType, nextClass);
      setRows((prev) => prev
        ? prev.map((r) => r.entityType === entityType ? updated : r)
        : prev);
      setPending((p) => {
        const next = { ...p };
        delete next[entityType];
        return next;
      });
    } catch (e) {
      setErr(e instanceof Error ? e.message : String(e));
    } finally {
      setSavingFor(null);
    }
  }

  if (err) {
    return (
      <ErrorBlock title="Merge policy unavailable" testId="merge-policy-error">
        {err}
      </ErrorBlock>
    );
  }
  if (rows == null) return <LoadingBlock testId="merge-policy-loading" />;

  return (
    <div data-test="merge-policy-screen">
      <Panel title="Merge policy (ADR-0042 Phase E)">
        <p className="ea-text-muted" style={{ marginTop: 0 }}>
          Per-entity-type conflict resolution for peer-carried
          operations. LWW: newer clientTimestamp wins + displaces head.
          COMMUTATIVE: numeric aggregates auto-sum. MANUAL (default):
          divergent writes land in conflict review for operator action.
        </p>
        <table className="ea-table" data-test="merge-policy-table">
          <thead>
            <tr>
              <th>Entity type</th>
              <th>Current class</th>
              <th>Change to</th>
              <th>Filter</th>
              <th>Last updated</th>
              <th />
            </tr>
          </thead>
          <tbody>
            {rows.map((r) => {
              const next = pending[r.entityType] ?? r.mergeClass;
              const dirty = next !== r.mergeClass;
              return (
                <tr key={r.entityType} data-test={`merge-policy-row-${r.entityType}`}>
                  <td><code>{r.entityType}</code></td>
                  <td><strong>{r.mergeClass}</strong></td>
                  <td>
                    <select
                      className="ea-input ea-input--sm"
                      value={next}
                      data-test={`merge-policy-class-${r.entityType}`}
                      onChange={(e) => setPending((p) => ({
                        ...p, [r.entityType]: e.target.value as MergeClass,
                      }))}>
                      <option value="LWW">LWW</option>
                      <option value="COMMUTATIVE">COMMUTATIVE</option>
                      <option value="MANUAL">MANUAL</option>
                    </select>
                  </td>
                  <td>
                    {r.appliesFilter && Object.keys(r.appliesFilter).length > 0
                      ? <code style={{ fontSize: 'var(--fs-xs)' }}>
                          {JSON.stringify(r.appliesFilter)}
                        </code>
                      : <span className="ea-text-muted">-</span>}
                  </td>
                  <td>{fmtAgo(r.updatedAt)}</td>
                  <td>
                    <button
                      type="button"
                      className="ea-btn ea-btn--primary ea-btn--sm"
                      disabled={!dirty || savingFor === r.entityType}
                      data-test={`merge-policy-save-${r.entityType}`}
                      onClick={() => void save(r.entityType)}>
                      {savingFor === r.entityType ? 'Saving...' : 'Save'}
                    </button>
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </Panel>
    </div>
  );
}
