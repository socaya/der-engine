import { useEffect, useMemo, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import * as edgeApi from '../../api/edgeApi';
import {
  Panel, Status, SyncStatusBar, TablePager, usePaged,
  entityTypeLabel, fmtAgo, fmtDate,
} from '../shared';
import { ErrorBlock, LoadingBlock } from '../../components/ScreenStates';
import { UiIcon } from '../../components/UiIcon';

/** `/admin/conflicts/history` — Resolved & synchronised conflict audit trail.
 *
 *  Demonstrates the full lifecycle from conflict detection → resolution
 *  (manual or configured policy) → re-queued & synchronised to Central DHIS2. */
export function ConflictHistory(): JSX.Element {
  const navigate = useNavigate();
  const [rows, setRows] = useState<edgeApi.ConflictHistoryRow[] | null>(null);
  const [err, setErr] = useState<string | null>(null);
  const [query, setQuery] = useState('');
  const [sourceFilter, setSourceFilter] = useState<'ALL' | 'SYNC' | 'WORKFLOW'>('ALL');
  const [outcomeFilter, setOutcomeFilter] = useState('ALL');

  async function reload(): Promise<void> {
    try {
      const res = await edgeApi.listConflictHistory(200);
      setRows(res.rows ?? []);
      setErr(null);
    } catch (e) {
      setErr(e instanceof Error ? e.message : String(e));
    }
  }

  useEffect(() => { reload().catch(() => undefined); }, []);

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    return (rows ?? []).filter((r) => {
      if (sourceFilter !== 'ALL' && r.source !== sourceFilter) return false;
      if (outcomeFilter !== 'ALL' && syncStatusOf(r).code !== outcomeFilter) return false;
      if (q && !r.entityRef.toLowerCase().includes(q)
          && !entityTypeLabel(r.entityType).toLowerCase().includes(q)
          && !(r.rationale ?? '').toLowerCase().includes(q)
          && !(r.resolvedBy ?? '').toLowerCase().includes(q)) {
        return false;
      }
      return true;
    });
  }, [rows, query, sourceFilter, outcomeFilter]);

  const paged = usePaged(filtered, 50);

  if (err) return <ErrorBlock title="Could not load conflict history" testId="err-conflict-history">{err}</ErrorBlock>;
  if (!rows) return <LoadingBlock testId="loading" />;

  const syncedCount = rows.filter((r) => syncStatusOf(r).code === 'SYNCED').length;

  return (
    <div className="ea-screen" data-test="conflict-history-screen">
      <SyncStatusBar
        tone="success"
        title="Resolved &amp; synced"
        statusLabel={`${rows.length} resolved${syncedCount > 0 ? ` · ${syncedCount} synced` : ''}`}
        subtitle={
          <span>Audit trail of detected conflicts, resolution decisions, and Central DHIS2 synchronisation status</span>
        }
        actions={
          <>
            <button type="button" className="ea-btn ea-btn--ghost ea-btn--sm"
                    onClick={() => { reload().catch(() => undefined); }}>
              <UiIcon icon="refresh" size={14} />
              <span>Refresh</span>
            </button>
            <Link to="/conflicts" className="ea-btn ea-btn--ghost ea-btn--sm">
              <UiIcon icon="attention" size={14} />
              <span>Needs review</span>
            </Link>
            <Link to="/conflicts/policy" className="ea-btn ea-btn--ghost ea-btn--sm">
              <UiIcon icon="cog" size={14} />
              <span>Resolution policy</span>
            </Link>
          </>
        }
      />

      <Panel title={`Resolved conflicts · ${filtered.length}`}
             action={
               <div className="ea-data-filterbar" role="group" aria-label="Filter resolved conflicts">
                 <input className="ea-input ea-input--compact" type="search"
                        placeholder="Search record, rationale, user"
                        value={query}
                        onChange={(e) => setQuery(e.target.value)} />
                 <select className="ea-input ea-input--compact"
                         aria-label="Filter by conflict source"
                         value={sourceFilter}
                         onChange={(e) => setSourceFilter(e.target.value as 'ALL' | 'SYNC' | 'WORKFLOW')}>
                   <option value="ALL">All sources</option>
                   <option value="SYNC">Sync conflicts</option>
                   <option value="WORKFLOW">Workflow conflicts</option>
                 </select>
                 <select className="ea-input ea-input--compact"
                         aria-label="Filter by sync outcome"
                         value={outcomeFilter}
                         onChange={(e) => setOutcomeFilter(e.target.value)}>
                   <option value="ALL">All outcomes</option>
                   <option value="SYNCED">Synced to Central</option>
                   <option value="QUEUED">Queued for sync</option>
                   <option value="LOCAL">Resolved locally</option>
                   <option value="DISCARDED">Discarded</option>
                 </select>
               </div>
             }>
        {filtered.length === 0 ? (
          <p className="ea-text-muted">
            {rows.length === 0
              ? 'No resolved conflicts recorded yet. Once conflicts are resolved manually or via policy, their resolution and sync outcomes appear here.'
              : 'No resolved conflicts match the current filter.'}
          </p>
        ) : (
          <div className="ea-table-wrap">
            <table className="ea-table ea-table--dense ea-table--selectable ea-table--nowrap"
                   data-test="conflict-history-table">
              <thead>
                <tr>
                  <th scope="col" className="ea-col-w-90">Source</th>
                  <th scope="col">Record type</th>
                  <th scope="col">Record ID</th>
                  <th scope="col">Decision &amp; rationale</th>
                  <th scope="col" className="ea-col-w-110">Resolved by</th>
                  <th scope="col" className="ea-col-w-140">Sync outcome</th>
                  <th scope="col" className="ea-col-w-110 ea-text-right">Resolved</th>
                </tr>
              </thead>
              <tbody>
                {paged.rows.map((r) => {
                  const st = syncStatusOf(r);
                  const dest = r.source === 'WORKFLOW' && r.runId
                    ? `/workflows/monitoring/runs/${r.runId}`
                    : r.followUpOperationId
                      ? `/data/queue/${r.followUpOperationId}`
                      : `/conflicts/${r.id}`;
                  return (
                    <tr key={`${r.source}-${r.id}`} onClick={() => navigate(dest)}>
                      <td className="ea-text-xs ea-text-muted">
                        {r.source === 'WORKFLOW' ? 'Workflow' : 'Sync'}
                      </td>
                      <td className="ea-fw-medium">{entityTypeLabel(r.entityType)}</td>
                      <td className="ea-mono ea-text-xs ea-text-muted">{r.entityRef}</td>
                      <td>
                        <div className="ea-text-xs">{decisionLabel(r.resolutionOutcome)}</div>
                        {r.rationale && (
                          <div className="ea-text-muted ea-text-xs">{r.rationale}</div>
                        )}
                      </td>
                      <td className="ea-text-xs ea-text-muted">{r.resolvedBy ?? 'Policy / system'}</td>
                      <td>
                        <Status tone={st.tone}>{st.label}</Status>
                      </td>
                      <td className="ea-text-muted ea-text-xs ea-text-right"
                          title={r.resolvedAt ? fmtDate(r.resolvedAt) : undefined}>
                        {r.resolvedAt ? fmtAgo(r.resolvedAt) : '—'}
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
            <TablePager {...paged.pagerProps} />
          </div>
        )}
      </Panel>
    </div>
  );
}

function decisionLabel(outcome: string): string {
  switch (outcome) {
    case 'CENTRAL_ACCEPTED': return 'Accepted local version';
    case 'CENTRAL_REJECTED': return 'Discarded local version';
    case 'RESOLVED_MANUALLY': return 'Resolved manually';
    case 'RESOLVED_AUTO': return 'Resolved by policy';
    case 'DISMISSED': return 'Dismissed';
    default: return outcome;
  }
}

function syncStatusOf(r: edgeApi.ConflictHistoryRow): {
  code: 'SYNCED' | 'QUEUED' | 'LOCAL' | 'DISCARDED';
  label: string;
  tone: 'success' | 'info' | 'warning' | 'muted';
} {
  if (r.followUpState === 'CENTRAL_ACCEPTED') {
    return { code: 'SYNCED', label: 'Synced to Central', tone: 'success' };
  }
  if (r.followUpState === 'PENDING' || r.followUpState === 'IN_FLIGHT' || r.followUpState === 'RETRYABLE') {
    return { code: 'QUEUED', label: 'Queued for sync', tone: 'info' };
  }
  if (r.followUpState === 'WORKFLOW_COMPILED') {
    return { code: 'SYNCED', label: 'Applied in compiler', tone: 'success' };
  }
  if (r.resolutionOutcome === 'CENTRAL_REJECTED' || r.resolutionOutcome === 'DISMISSED') {
    return { code: 'DISCARDED', label: 'Discarded', tone: 'muted' };
  }
  return { code: 'LOCAL', label: 'Resolved locally', tone: 'success' };
}
