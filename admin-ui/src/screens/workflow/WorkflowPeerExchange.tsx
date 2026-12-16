import { useEffect, useMemo, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import * as edgeApi from '../../api/edgeApi';
import { Panel, Status, SyncStatusBar, fmtAgo } from '../shared';
import { EmptyBlock, LoadingBlock } from '../../components/ScreenStates';
import { UiIcon } from '../../components/UiIcon';
import { canOwnWorkflowStep, deviceOptionLabel } from '../../components/ApprovalBadge';
import { WorkflowImportInbox } from './WorkflowImportInbox';

/**
 * `/admin/workflows/peer-exchange` — Peer Device Handoffs.
 *
 * Peer registration and network links live under Devices & Network
 * (`/devices`, `/network/peers`, `/network/mesh`). Inside Workflows,
 * this screen tracks actual workflow records being handed off from one
 * device/service point to the next, plus inbound peer bundles.
 */

type Tab = 'outbound' | 'inbound';

interface HandoffRecord {
  runId: string;
  businessKey: string;
  workflowId: string;
  workflowName: string;
  stepId: string;
  stepName: string;
  stepOrdinal: number;
  fromDevice: string;
  nextDevice: string;
  nextDeviceId: string | null;
  ownerRole: string;
  readiness: 'READY' | 'BLOCKED';
  updatedAt: string;
}

export function WorkflowPeerExchange(): JSX.Element {
  const navigate = useNavigate();
  const [active, setActive] = useState<Tab>('outbound');
  const [queueRows, setQueueRows] = useState<edgeApi.WorkflowQueueRow[] | null>(null);
  const [drafts, setDrafts] = useState<edgeApi.WorkflowDraftRow[]>([]);
  const [devices, setDevices] = useState<edgeApi.EdgeDeviceRow[]>([]);
  const [query, setQuery] = useState('');
  const [readinessFilter, setReadinessFilter] = useState<'ALL' | 'READY' | 'BLOCKED'>('ALL');
  const [deviceFilter, setDeviceFilter] = useState<string>('ALL');

  async function reload(): Promise<void> {
    const [qRes, dRes, devRes] = await Promise.allSettled([
      edgeApi.workflowQueue({ allDevices: true }),
      edgeApi.getWorkflowDrafts(100),
      edgeApi.listDevices(),
    ]);
    if (qRes.status === 'fulfilled') setQueueRows(qRes.value.rows);
    else setQueueRows([]);
    if (dRes.status === 'fulfilled') setDrafts(dRes.value.rows);
    if (devRes.status === 'fulfilled') setDevices(devRes.value.devices ?? []);
  }

  useEffect(() => { reload().catch(() => undefined); }, []);

  const deviceNameById = useMemo(() => {
    const m = new Map<string, string>();
    devices.forEach((d) => m.set(d.deviceId, d.displayName ?? d.deviceId.slice(0, 10)));
    return m;
  }, [devices]);

  /* Every device is visible in the filter; non-approved are disabled
   * with a suffix so a handoff about to fail stays obvious. */
  const pickerDevices = useMemo(() => {
    return [...devices].sort((a, b) => {
      if (a.status === 'APPROVED' && b.status !== 'APPROVED') return -1;
      if (a.status !== 'APPROVED' && b.status === 'APPROVED') return 1;
      return (a.displayName ?? a.deviceId).localeCompare(b.displayName ?? b.deviceId);
    });
  }, [devices]);

  const handoffs = useMemo((): HandoffRecord[] => {
    const latestContribByRun = new Map<string, edgeApi.WorkflowDraftRow>();
    for (const d of drafts) {
      const prev = latestContribByRun.get(d.runId);
      if (!prev || d.submittedAt > prev.submittedAt) {
        latestContribByRun.set(d.runId, d);
      }
    }
    return (queueRows ?? []).map((r) => {
      const prev = latestContribByRun.get(r.runId);
      const fromDevice = prev?.submittedDeviceName
        ?? (prev?.submittedDeviceId
          ? (deviceNameById.get(prev.submittedDeviceId) ?? prev.submittedDeviceId.slice(0, 10))
          : 'Initial intake');
      const nextDevice = r.ownerDeviceId
        ? (deviceNameById.get(r.ownerDeviceId) ?? r.ownerDeviceId.slice(0, 10))
        : 'Any eligible device';
      return {
        runId: r.runId,
        businessKey: r.businessKey,
        workflowId: r.workflowId,
        workflowName: r.workflowName,
        stepId: r.stepId,
        stepName: r.stepName,
        stepOrdinal: r.stepOrdinal,
        fromDevice,
        nextDevice,
        nextDeviceId: r.ownerDeviceId,
        ownerRole: r.ownerRole,
        readiness: r.readiness,
        updatedAt: r.runUpdatedAt,
      };
    });
  }, [queueRows, drafts, deviceNameById]);

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    return handoffs.filter((h) => {
      if (readinessFilter !== 'ALL' && h.readiness !== readinessFilter) return false;
      if (deviceFilter !== 'ALL' && h.nextDeviceId !== deviceFilter) return false;
      if (q && !h.workflowName.toLowerCase().includes(q)
          && !h.businessKey.toLowerCase().includes(q)
          && !h.stepName.toLowerCase().includes(q)
          && !h.fromDevice.toLowerCase().includes(q)
          && !h.nextDevice.toLowerCase().includes(q)) {
        return false;
      }
      return true;
    });
  }, [handoffs, query, readinessFilter, deviceFilter]);

  return (
    <div className="ea-screen" data-test="peer-exchange-root">
      <SyncStatusBar
        tone="info"
        title="Peer handoff"
        statusLabel={
          active === 'outbound'
            ? `${handoffs.length} active handoff${handoffs.length === 1 ? '' : 's'}`
            : 'Inbound inbox'
        }
        subtitle={
          <span>Workflow records routed between peer devices · Manage peer registrations under Devices &amp; Network</span>
        }
        actions={
          <>
            <button type="button" className="ea-btn ea-btn--ghost ea-btn--sm"
                    onClick={() => { reload().catch(() => undefined); }}>
              <UiIcon icon="refresh" size={14} />
              <span>Refresh</span>
            </button>
            <Link to="/workflows/manage"
                  className="ea-btn ea-btn--ghost ea-btn--sm"
                  data-cross-module="Workflows"
                  data-test="peer-exchange-open-catalogue">
              <UiIcon icon="metadata" size={14} />
              <span>Templates</span>
            </Link>
            <Link to="/devices"
                  className="ea-btn ea-btn--ghost ea-btn--sm"
                  data-cross-module="Devices">
              <UiIcon icon="tablet" size={14} />
              <span>Devices</span>
            </Link>
            <Link to="/network/peers"
                  className="ea-btn ea-btn--ghost ea-btn--sm"
                  data-cross-module="Network"
                  data-test="peer-exchange-open-wg-peers">
              <UiIcon icon="peer" size={14} />
              <span>Network peers</span>
            </Link>
          </>
        }
      />
      <h1 className="ea-visually-hidden" data-test="peer-exchange-heading">
        Peer handoff
      </h1>

      <div className="ea-tabs" role="tablist"
           aria-label="Workflow handoff views" style={{ marginBottom: 16 }}>
        <button type="button" role="tab" aria-selected={active === 'outbound'}
                 className={'ea-tab' + (active === 'outbound' ? ' ea-tab--active' : '')}
                 data-test="peer-exchange-tab-outbound"
                 onClick={() => setActive('outbound')}>
          Device handoffs
        </button>
        <button type="button" role="tab" aria-selected={active === 'inbound'}
                 className={'ea-tab' + (active === 'inbound' ? ' ea-tab--active' : '')}
                 data-test="peer-exchange-tab-inbound"
                 onClick={() => setActive('inbound')}>
          Inbound bundles
        </button>
      </div>

      <div hidden={active !== 'outbound'}>
        {queueRows == null ? (
          <LoadingBlock testId="peer-handoffs-loading" />
        ) : (
          <Panel title={`Records in handoff · ${filtered.length}`}
                 action={
                   <div className="ea-data-filterbar" role="group" aria-label="Filter handoff records">
                     <input className="ea-input ea-input--compact" type="search"
                            placeholder="Search run, workflow, device"
                            value={query}
                            onChange={(e) => setQuery(e.target.value)} />
                     <select className="ea-input ea-input--compact"
                             aria-label="Filter by readiness"
                             value={readinessFilter}
                             onChange={(e) => setReadinessFilter(e.target.value as 'ALL' | 'READY' | 'BLOCKED')}>
                       <option value="ALL">All states</option>
                       <option value="READY">Ready for next device</option>
                       <option value="BLOCKED">Waiting on prior step</option>
                     </select>
                     <select className="ea-input ea-input--compact"
                             aria-label="Filter by next device"
                             value={deviceFilter}
                             onChange={(e) => setDeviceFilter(e.target.value)}>
                       <option value="ALL">All target devices</option>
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
              <EmptyBlock title="No active handoffs" testId="peer-handoffs-empty">
                No workflow records are currently moving between peer devices for the selected filter.
              </EmptyBlock>
            ) : (
              <div className="ea-table-wrap">
                <table className="ea-table ea-table--dense ea-table--selectable ea-table--nowrap"
                       data-test="peer-handoffs-table">
                  <thead>
                    <tr>
                      <th>Workflow · record</th>
                      <th>Next stage</th>
                      <th>From device</th>
                      <th>Next peer device</th>
                      <th className="ea-col-w-110">State</th>
                      <th className="ea-col-w-110 ea-text-right">Updated</th>
                    </tr>
                  </thead>
                  <tbody>
                    {filtered.map((h) => (
                      <tr key={`${h.runId}:${h.stepId}`}
                          onClick={() => navigate(`/workflows/monitoring/runs/${h.runId}`)}>
                        <td>
                          <div className="ea-fw-medium">{h.workflowName}</div>
                          <div className="ea-text-muted ea-mono ea-text-xs">{h.businessKey}</div>
                        </td>
                        <td>
                          <strong>#{h.stepOrdinal}</strong> {h.stepName}
                        </td>
                        <td className="ea-text-xs ea-text-muted">{h.fromDevice}</td>
                        <td>
                          <div className="ea-text-xs">{h.nextDevice}</div>
                          <div className="ea-text-muted ea-text-xs">{h.ownerRole}</div>
                        </td>
                        <td>
                          <Status tone={h.readiness === 'READY' ? 'success' : 'muted'}>
                            {h.readiness === 'READY' ? 'Ready' : 'Blocked'}
                          </Status>
                        </td>
                        <td className="ea-text-muted ea-text-xs ea-text-right" title={h.updatedAt}>
                          {fmtAgo(h.updatedAt)}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </Panel>
        )}
      </div>

      <div hidden={active !== 'inbound'}>
        <WorkflowImportInbox embedded />
      </div>
    </div>
  );
}
