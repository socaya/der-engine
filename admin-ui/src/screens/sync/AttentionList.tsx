import { useEffect, useMemo, useState } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import * as edgeApi from '../../api/edgeApi';
import {
  Panel, fmtDate, fmtAgo, usePaged, TablePager, entityTypeIcon,
  entityTypeLabel, ScopedFilterChip, SyncStatusBar, RowMenu, Status,
  confirmThenRun,
} from '../shared';
import { UiIcon } from '../../components/UiIcon';
import { ErrorBlock, LoadingBlock } from '../../components/ScreenStates';
import { PolicyPausedBanner } from '../../components/PolicyPausedBanner';

/** DER Sync requirements §9. "Needs review" consolidates sync conflicts,
 *  central rejections, repeated sync failures, and open workflow-level
 *  field conflicts into one standalone Conflicts & Review surface. */
export function problemFor(r: edgeApi.ConflictRow): { label: string; summary: string } {
  const s = (r.state ?? '').toUpperCase();
  if (s === 'CONFLICT_REVIEW') return {
    label: 'Record changed on both sides',
    summary: 'This record was changed locally while the same record was also changed in Central DHIS2.',
  };
  if (s === 'CENTRAL_REJECTED') return {
    label: 'Rejected by Central DHIS2',
    summary: 'Central DHIS2 rejected this record. Review the response and either accept the local version or re-capture.',
  };
  if (s === 'RETRYABLE' && r.attemptCount >= 5) return {
    label: 'Repeated sync failure',
    summary: `This record has failed ${r.attemptCount} sync attempts and is now waiting for operator review.`,
  };
  if (s === 'UNKNOWN_OUTCOME') return {
    label: 'Unconfirmed acknowledgement',
    summary: 'DER could not confirm whether Central DHIS2 accepted this record. It will be verified on the next attempt.',
  };
  return {
    label: 'Needs review',
    summary: 'This record did not synchronise automatically. Review and choose how to resolve it.',
  };
}

export function priorityFor(r: edgeApi.ConflictRow): 'High' | 'Medium' | 'Low' {
  if (r.attemptCount >= 5) return 'High';
  if (r.attemptCount >= 2) return 'Medium';
  return 'Low';
}

export function ConflictList(): JSX.Element {
  const navigate = useNavigate();
  const [searchParams, setSearchParams] = useSearchParams();
  const workflowRunId = searchParams.get('workflowRunId');
  const [rows, setRows] = useState<edgeApi.ConflictRow[] | null>(null);
  const [wfConflicts, setWfConflicts] = useState<edgeApi.WorkflowConflictRow[]>([]);
  const [err, setErr] = useState<string | null>(null);
  const [query, setQuery] = useState('');
  const [typeFilter, setTypeFilter] = useState('ALL');
  const [priorityFilter, setPriorityFilter] = useState<'ALL' | 'High' | 'Medium' | 'Low'>('ALL');

  async function reload(): Promise<void> {
    try {
      const [syncRows, wfRes] = await Promise.allSettled([
        edgeApi.listConflicts(100),
        edgeApi.getWorkflowConflicts ? edgeApi.getWorkflowConflicts(100) : Promise.resolve({ rows: [] }),
      ]);
      if (syncRows.status === 'fulfilled') {
        setRows(syncRows.value);
        setErr(null);
      } else {
        setErr(syncRows.reason instanceof Error ? syncRows.reason.message : String(syncRows.reason));
      }
      if (wfRes.status === 'fulfilled' && Array.isArray(wfRes.value?.rows)) {
        setWfConflicts(wfRes.value.rows);
      }
    } catch (e) {
      setErr(e instanceof Error ? e.message : String(e));
    }
  }
  useEffect(() => { reload().catch(() => undefined); }, []);

  async function resolveFor(id: string, outcome: 'ACCEPTED' | 'REJECTED'): Promise<void> {
    try { await edgeApi.resolveConflict(id, outcome); await reload(); }
    catch { /* ignore */ }
  }

  const entityTypes = useMemo(() => {
    const s = new Set<string>();
    (rows ?? []).forEach((r) => s.add(r.entityType));
    return Array.from(s).sort();
  }, [rows]);

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    return (rows ?? []).filter((r) => {
      if (typeFilter !== 'ALL' && r.entityType !== typeFilter) return false;
      if (priorityFilter !== 'ALL' && priorityFor(r) !== priorityFilter) return false;
      if (q) {
        const p = problemFor(r);
        if (!r.entityRef.toLowerCase().includes(q)
            && !entityTypeLabel(r.entityType).toLowerCase().includes(q)
            && !p.label.toLowerCase().includes(q)) {
          return false;
        }
      }
      return true;
    });
  }, [rows, query, typeFilter, priorityFilter]);

  const paged = usePaged(filtered, 50);

  if (err) return <ErrorBlock title="Review list failed" testId="err-conflicts">{err}</ErrorBlock>;
  if (!rows) return <LoadingBlock testId="loading" />;

  const totalOpen = rows.length + wfConflicts.length;

  return (
    <div className="ea-screen">
      <PolicyPausedBanner />
      {workflowRunId && (
        <ScopedFilterChip
          label={`Workflow run ${workflowRunId.slice(0, 8)}`}
          openTo={`/workflows/monitoring/runs/${encodeURIComponent(workflowRunId)}`}
          openLabel="Open run"
          onClear={() => {
            const next = new URLSearchParams(searchParams);
            next.delete('workflowRunId');
            setSearchParams(next, { replace: true });
          }}
        />
      )}
      <SyncStatusBar
        tone={totalOpen === 0 ? 'success' : 'warning'}
        title="Needs review"
        statusLabel={totalOpen === 0 ? 'All clear' : `${totalOpen} item${totalOpen === 1 ? '' : 's'} to review`}
        subtitle={
          <span>
            Detected sync conflicts and competing edits awaiting resolution before Central DHIS2 synchronisation
          </span>
        }
        actions={
          <>
            <button type="button" className="ea-btn ea-btn--ghost ea-btn--sm"
                    onClick={() => { reload().catch(() => undefined); }}>
              <UiIcon icon="refresh" size={14} />
              <span>Refresh</span>
            </button>
            <Link to="/conflicts/history" className="ea-btn ea-btn--ghost ea-btn--sm">
              <UiIcon icon="history" size={14} />
              <span>Resolved &amp; synced</span>
            </Link>
            <Link to="/conflicts/policy" className="ea-btn ea-btn--ghost ea-btn--sm">
              <UiIcon icon="cog" size={14} />
              <span>Resolution policy</span>
            </Link>
          </>
        }
      />

      <Panel title={rows.length === 0 ? 'All clear' : `Sync conflicts · ${filtered.length}${filtered.length === rows.length ? '' : ' of ' + rows.length}`}
             action={
               rows.length > 0 ? (
                 <div className="ea-data-filterbar" role="group" aria-label="Filter conflicts">
                   <input className="ea-input ea-input--compact" type="search"
                          placeholder="Search record ID or problem"
                          value={query}
                          onChange={(e) => setQuery(e.target.value)} />
                   <select className="ea-input ea-input--compact"
                           aria-label="Filter by record type"
                           value={typeFilter}
                           onChange={(e) => setTypeFilter(e.target.value)}>
                     <option value="ALL">All record types</option>
                     {entityTypes.map((t) => (
                       <option key={t} value={t}>{entityTypeLabel(t)}</option>
                     ))}
                   </select>
                   <select className="ea-input ea-input--compact"
                           aria-label="Filter by priority"
                           value={priorityFilter}
                           onChange={(e) => setPriorityFilter(e.target.value as 'ALL' | 'High' | 'Medium' | 'Low')}>
                     <option value="ALL">All priorities</option>
                     <option value="High">High</option>
                     <option value="Medium">Medium</option>
                     <option value="Low">Low</option>
                   </select>
                 </div>
               ) : undefined
             }>
        {rows.length === 0 ? (
          <p className="ea-text-muted">
            Every captured record either reached Central DHIS2 or is still safely queued.
          </p>
        ) : filtered.length === 0 ? (
          <p className="ea-text-muted">
            No conflicts match the current filter.
          </p>
        ) : (
          <div className="ea-table-wrap">
            <table className="ea-table ea-table--dense ea-table--selectable" style={{ width: '100%' }}>
              <thead><tr>
                <th scope="col" className="ea-col-w-32"></th>
                <th scope="col">Record type</th>
                <th scope="col">Record ID</th>
                <th scope="col">Problem</th>
                <th scope="col">Why</th>
                <th scope="col" className="ea-col-w-90">Priority</th>
                <th scope="col" className="ea-col-w-90">Since</th>
                <th scope="col" className="ea-col-w-48" aria-label="Actions"></th>
              </tr></thead>
              <tbody>
                {paged.rows.map((r) => {
                  const problem = problemFor(r);
                  const prio = priorityFor(r);
                  return (
                    <tr key={r.operationId}
                        onClick={() => navigate(`/conflicts/${r.operationId}`)}
                        data-test={`ea13-row-${r.operationId}`}>
                      <td style={{ textAlign: 'center', color: 'var(--der-ink-500)' }} aria-hidden="true"
                          title={entityTypeLabel(r.entityType)}>
                        <UiIcon icon={entityTypeIcon(r.entityType)} size={18} />
                      </td>
                      <td className="ea-fw-medium">{entityTypeLabel(r.entityType)}</td>
                      <td className="ea-text-muted ea-mono ea-text-sm">{r.entityRef}</td>
                      <td className="ea-fw-medium">{problem.label}</td>
                      <td className="ea-text-muted">{problem.summary}</td>
                      <td>
                        <Status tone={prio === 'High' ? 'danger' : prio === 'Medium' ? 'warning' : 'info'}>
                          {prio}
                        </Status>
                      </td>
                      <td className="ea-text-muted ea-text-xs"
                          title={fmtDate(r.createdAt)}>{fmtAgo(r.createdAt)}</td>
                      <td className="ea-text-right" onClick={(e) => e.stopPropagation()}>
                        <RowMenu items={[
                          { label: 'Review & resolve', to: `/conflicts/${r.operationId}` },
                          { label: 'Mark resolved (keep local, do not resend)',
                            onSelect: () => {
                              confirmThenRun(
                                `Mark ${entityTypeLabel(r.entityType)} "${r.entityRef}" as resolved locally without resending it to Central DHIS2? (Open "Review & resolve" to compare values or retry sync instead.)`,
                                () => { resolveFor(r.operationId, 'ACCEPTED').catch(() => undefined); });
                            } },
                          { label: 'Discard local version', danger: true,
                            onSelect: () => {
                              confirmThenRun(
                                `Discard the local version of ${entityTypeLabel(r.entityType)} "${r.entityRef}"? The local change will be marked rejected and will not be sent to Central DHIS2.`,
                                () => { resolveFor(r.operationId, 'REJECTED').catch(() => undefined); });
                            } },
                        ]} />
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

      {wfConflicts.length > 0 && (
        <Panel title={`Workflow field conflicts · ${wfConflicts.length}`}
               action={<Link to="/workflows/monitoring" className="ea-link-btn">Open monitoring →</Link>}>
          <div className="ea-table-wrap">
            <table className="ea-table ea-table--dense ea-table--selectable ea-table--nowrap">
              <thead>
                <tr>
                  <th scope="col">Workflow</th>
                  <th scope="col">Run</th>
                  <th scope="col">Category</th>
                  <th scope="col" className="ea-col-w-110">Detected</th>
                </tr>
              </thead>
              <tbody>
                {wfConflicts.map((c) => (
                  <tr key={c.conflictId}
                      onClick={() => navigate(`/workflows/monitoring/runs/${c.runId}`)}>
                    <td className="ea-fw-medium">{c.workflowName ?? '—'}</td>
                    <td className="ea-mono ea-text-xs">{c.businessKey}</td>
                    <td className="ea-text-muted">{c.category}</td>
                    <td className="ea-text-muted ea-text-xs" title={c.detectedAt}>
                      {fmtAgo(c.detectedAt)}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </Panel>
      )}
    </div>
  );
}
