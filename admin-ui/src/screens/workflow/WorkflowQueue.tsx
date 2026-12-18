import { useEffect, useMemo, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import * as edgeApi from '../../api/edgeApi';
import { EmptyBlock, ErrorBlock, LoadingBlock } from '../../components/ScreenStates';
import { Panel, Status, SyncStatusBar, RowMenu, type RowMenuItem,
         usePaged, TablePager, fmtAgo } from '../shared';
import { UiIcon } from '../../components/UiIcon';
import { canOwnWorkflowStep, deviceOptionLabel } from '../../components/ApprovalBadge';

export interface WorkflowQueueProps {
  api?: Pick<typeof edgeApi, 'workflowQueue'>;
}

/** `/admin/workflows/queue` — Distributed Working Lists (Handover Queues).
 *
 *  Live working list per device / service point. Subscribes to the DER
 *  SSE stream (`/edge-api/v1/workflows/queue/stream`) so items move
 *  automatically from BLOCKED → READY → COMPLETE across devices as
 *  upstream workflow stages finish. */
export function WorkflowQueue({ api = edgeApi }:
    WorkflowQueueProps = {}): JSX.Element {
  const navigate = useNavigate();
  const [rows, setRows] = useState<edgeApi.WorkflowQueueRow[] | null>(null);
  const [filter, setFilter] = useState<'ALL' | 'READY' | 'BLOCKED'>('ALL');
  const [workflowFilter, setWorkflowFilter] = useState<string>('ALL');
  const [deviceId, setDeviceId] = useState<string | ''>('');
  const [devices, setDevices] = useState<edgeApi.EdgeDeviceRow[]>([]);
  const [error, setError] = useState<string | null>(null);

  async function reload(scope?: string): Promise<void> {
    try {
      // "" = All devices → force server to drop any saved pref.
      // non-empty → explicit scope.
      const r = await api.workflowQueue(
        scope === '' ? { allDevices: true } : { deviceId: scope });
      setRows(r.rows);
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    }
  }

  useEffect(() => {
    edgeApi.listDevices().then((d) => setDevices(d.devices ?? [])).catch(() => undefined);
    // Load saved pref into the local picker so operators see what the
    // auto-scope is bound to.
    edgeApi.readAllUserPrefs()
      .then((p) => {
        const pref = p.prefs?.[edgeApi.PREF_PREFERRED_DEVICE];
        if (pref) setDeviceId(pref);
      })
      .catch(() => undefined);
  }, []);

  useEffect(() => {
    reload(deviceId).catch(() => undefined);
    const es = new EventSource('/edge-api/v1/workflows/queue/stream');
    es.addEventListener('queue.invalidate',
      () => { reload(deviceId).catch(() => undefined); });
    const safetyNet = window.setInterval(
      () => { reload(deviceId).catch(() => undefined); }, 60_000);
    return () => {
      es.close();
      window.clearInterval(safetyNet);
    };
    // Why: reload closes over state; re-run only when api/deviceId changes.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [api, deviceId]);

  /* Device picker surfaces every known device — approval state is shown
   * as a label suffix + disabled option so operators can see *why* a
   * device isn't selectable instead of it silently vanishing. */
  const pickerDevices = useMemo(() => {
    return [...devices].sort((a, b) => {
      if (a.status === 'APPROVED' && b.status !== 'APPROVED') return -1;
      if (a.status !== 'APPROVED' && b.status === 'APPROVED') return 1;
      return (a.displayName ?? a.deviceId).localeCompare(b.displayName ?? b.deviceId);
    });
  }, [devices]);

  const deviceNameById = useMemo(() => {
    const m = new Map<string, string>();
    devices.forEach((d) => m.set(d.deviceId, d.displayName ?? d.deviceId.slice(0, 12)));
    return m;
  }, [devices]);

  const workflowOptions = useMemo(() => {
    const m = new Map<string, string>();
    (rows ?? []).forEach((r) => m.set(r.workflowId, r.workflowName));
    return Array.from(m.entries()).sort((a, b) => a[1].localeCompare(b[1]));
  }, [rows]);

  const filtered = useMemo(() => {
    return (rows ?? []).filter((r) => {
      if (filter !== 'ALL' && r.readiness !== filter) return false;
      if (workflowFilter !== 'ALL' && r.workflowId !== workflowFilter) return false;
      return true;
    });
  }, [rows, filter, workflowFilter]);

  const readyCount = (rows ?? []).filter((r) => r.readiness === 'READY').length;
  const blockedCount = (rows ?? []).length - readyCount;

  /* `usePaged` must stay above every early-return so React sees the
   * same hook order on every render. */
  const paged = usePaged(filtered, 25);

  if (error) {
    return <ErrorBlock title="Queue load failed"
                        testId="queue-error">{error}</ErrorBlock>;
  }
  if (rows == null) {
    return <LoadingBlock testId="queue-loading" />;
  }

  const totalIssues = rows.reduce((a, r) => a + r.validationErrorCount, 0);
  const tone: 'success' | 'info' | 'warning' | 'muted' = rows.length === 0
    ? 'muted'
    : totalIssues > 0
      ? 'warning'
      : blockedCount === 0
        ? 'success'
        : 'info';
  const statusLabel = rows.length === 0
    ? 'Queue empty'
    : totalIssues > 0
      ? `${totalIssues} issue${totalIssues === 1 ? '' : 's'} · ${readyCount} ready · ${blockedCount} blocked`
      : `${readyCount} ready · ${blockedCount} blocked`;

  return (
    <div className="ea-screen" data-test="queue-root">
      <SyncStatusBar
        tone={tone}
        title="Working lists"
        statusLabel={statusLabel}
        subtitle={
          <span>Live handover queue across devices · Moves automatically as upstream stages complete</span>
        }
        actions={
          <>
            <Link to="/workflows"
                  className="ea-btn ea-btn--ghost ea-btn--sm"
                  data-cross-module="Workflows"
                  data-test="queue-open-activity">
              <UiIcon icon="overview" size={14} />
              <span>Overview</span>
            </Link>
            <Link to="/workflows/monitoring"
                  className="ea-btn ea-btn--ghost ea-btn--sm"
                  data-cross-module="Workflows"
                  data-test="queue-open-monitoring">
              <UiIcon icon="analytics" size={14} />
              <span>Monitoring</span>
            </Link>
            <Link to="/workflows/peer-exchange"
                  className="ea-btn ea-btn--ghost ea-btn--sm"
                  data-cross-module="Workflows">
              <UiIcon icon="peer" size={14} />
              <span>Peer handoff</span>
            </Link>
          </>
        }
      />
      <h1 className="ea-visually-hidden" data-test="queue-heading">Working lists</h1>

      <Panel title={`${filtered.length} step${filtered.length === 1 ? '' : 's'}${filter === 'ALL' && workflowFilter === 'ALL' ? '' : ' of ' + rows.length}`}
             action={
               <div className="ea-data-filterbar" role="group" aria-label="Filters">
                 <select className="ea-input ea-input--compact"
                         data-test="queue-readiness-filter"
                         value={filter}
                         onChange={(e) => setFilter(e.target.value as typeof filter)}
                         aria-label="Filter queue by readiness">
                   <option value="ALL">All ({rows.length})</option>
                   <option value="READY">Ready ({readyCount})</option>
                   <option value="BLOCKED">Blocked ({blockedCount})</option>
                 </select>
                 {workflowOptions.length > 1 && (
                   <select className="ea-input ea-input--compact"
                           aria-label="Filter queue by workflow"
                           value={workflowFilter}
                           onChange={(e) => setWorkflowFilter(e.target.value)}>
                     <option value="ALL">All workflows</option>
                     {workflowOptions.map(([id, name]) => (
                       <option key={id} value={id}>{name}</option>
                     ))}
                   </select>
                 )}
                 <select className="ea-input ea-input--compact"
                         data-test="queue-device-filter"
                         value={deviceId}
                         onChange={(e) => {
                           const v = e.target.value;
                           setDeviceId(v);
                           if (v === '') {
                             edgeApi.deleteUserPref(edgeApi.PREF_PREFERRED_DEVICE)
                               .catch(() => undefined);
                           } else {
                             edgeApi.writeUserPref(edgeApi.PREF_PREFERRED_DEVICE, v)
                               .catch(() => undefined);
                           }
                         }}
                         aria-label="Filter queue by device">
                   <option value="">All devices</option>
                   {pickerDevices.map((d) => (
                     <option key={d.deviceId} value={d.deviceId}
                             disabled={!canOwnWorkflowStep(d.status)}
                             title={canOwnWorkflowStep(d.status)
                               ? undefined
                               : 'Only approved devices can own workflow steps.'}>
                       {deviceOptionLabel(d)}
                     </option>
                   ))}
                 </select>
               </div>
             }>
        {filtered.length === 0 ? (
          <EmptyBlock title={rows.length === 0 ? 'Queue empty' : 'Nothing here'}
                      testId="queue-empty">
            {rows.length === 0
              ? 'No steps are waiting on this service point right now.'
              : 'No steps match the current device and filter scope.'}
          </EmptyBlock>
        ) : (
          <div className="ea-table-wrap">
            <table className="ea-table ea-table--dense ea-table--selectable ea-table--nowrap" data-test="queue-table">
              <thead>
                <tr>
                  <th scope="col">Workflow</th>
                  <th scope="col" className="ea-col-w-140">Run</th>
                  <th scope="col">Next step</th>
                  <th scope="col" className="ea-col-w-140">Target device · role</th>
                  <th scope="col" className="ea-col-w-110">Readiness</th>
                  <th scope="col" className="ea-col-w-100">Issues</th>
                  <th scope="col" className="ea-col-w-110 ea-text-right">Updated</th>
                  <th scope="col" className="ea-col-w-48 ea-text-right" aria-label="Actions"></th>
                </tr>
              </thead>
              <tbody>
                {paged.rows.map((r) => {
                  const targetDevice = r.ownerDeviceId
                    ? (deviceNameById.get(r.ownerDeviceId) ?? r.ownerDeviceId.slice(0, 10))
                    : 'Any device';
                  const menuItems: RowMenuItem[] = [
                    { label: 'Open run & DHIS2 assembly',
                      to: `/workflows/monitoring/runs/${r.runId}`,
                      dataTest: `queue-row-${r.runId}-${r.stepId}-open` },
                    { label: 'Open workflow template',
                      to: `/workflows/${r.workflowId}` },
                  ];
                  if (r.validationErrorCount > 0) {
                    menuItems.push({
                      label: `View ${r.validationErrorCount} issue${r.validationErrorCount === 1 ? '' : 's'}`,
                      to: `/workflows/runs/${r.runId}/validation`,
                    });
                  }
                  return (
                    <tr key={`${r.runId}-${r.stepId}`}
                        data-test={`queue-row-${r.runId}-${r.stepId}`}
                        className={r.readiness === 'BLOCKED' ? 'is-dim' : ''}
                        onClick={() => navigate(`/workflows/monitoring/runs/${r.runId}`)}>
                      <td className="ea-fw-medium" title={r.workflowName}>
                        {r.workflowName}
                      </td>
                      <td className="ea-mono ea-text-xs ea-text-muted" title={r.runId}>
                        {r.businessKey ?? r.runId.slice(0, 8)}
                      </td>
                      <td title={r.stepName}>
                        <strong>#{r.stepOrdinal}</strong>{' '}{r.stepName}
                      </td>
                      <td>
                        <div className="ea-text-xs">{targetDevice}</div>
                        <div className="ea-text-muted ea-text-xs">{r.ownerRole}</div>
                      </td>
                      <td data-test={`queue-row-${r.runId}-${r.stepId}-readiness`}>
                        <ReadinessPill readiness={r.readiness} />
                      </td>
                      <td onClick={(e) => e.stopPropagation()}>
                        {r.validationErrorCount > 0 ? (
                          <Link to={`/workflows/runs/${r.runId}/validation`}
                                data-test={`queue-row-${r.runId}-${r.stepId}-issues`}
                                style={{ textDecoration: 'none' }}>
                            <Status tone="danger">
                              {r.validationErrorCount} issue{r.validationErrorCount === 1 ? '' : 's'}
                            </Status>
                          </Link>
                        ) : (
                          <span className="ea-text-muted">—</span>
                        )}
                      </td>
                      <td className="ea-text-muted ea-text-xs ea-text-right" title={r.runUpdatedAt}>
                        {fmtAgo(r.runUpdatedAt)}
                      </td>
                      <td className="ea-text-right" onClick={(e) => e.stopPropagation()}>
                        <RowMenu items={menuItems} />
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

function ReadinessPill({ readiness }: { readiness: 'READY' | 'BLOCKED' }): JSX.Element {
  return (
    <span data-test={`queue-pill-${readiness.toLowerCase()}`}>
      {readiness === 'READY'
        ? <Status tone="success">Ready</Status>
        : <Status tone="muted">Blocked</Status>}
    </span>
  );
}
