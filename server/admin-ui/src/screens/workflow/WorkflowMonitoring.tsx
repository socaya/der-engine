import { useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import * as edgeApi from '../../api/edgeApi';
import { Panel, SyncStatusBar, Status,
         type SyncStatusTone, fmtAgo } from '../shared';
import { ErrorBlock, LoadingBlock } from '../../components/ScreenStates';
import { UiIcon } from '../../components/UiIcon';

/**
 * §2.3.59 — Workflow monitoring. Admin-side read-only dashboard that
 * answers:
 *   • Where is work pooling up?    → depth per workflow × step
 *   • Who's falling behind?         → oldest ready step per owner device
 *   • What's moving?                → high-level counts
 *
 * Uses only the existing /workflows/queue endpoint; richer latency
 * telemetry (percentiles, prefetch readiness) is a follow-up that
 * needs a server-side step-transition record.
 */

export interface WorkflowMonitoringProps {
  api?: Pick<typeof edgeApi, 'workflowQueue' | 'listDevices'
                             | 'getWorkflowMetrics'
                             | 'getWorkflowActivityFeed'
                             | 'getWorkflowBlockages'
                             | 'getWorkflowIssues'
                             | 'getWorkflowConflicts'
                             | 'getWorkflowActivitySummary'
                             | 'getWorkflowDrafts'>;
}

function PrefetchReadinessTable({ devices }: {
  devices: edgeApi.EdgeDeviceRow[];
}): JSX.Element {
  const [pendingByDevice, setPendingByDevice] = useState<Map<string, number>>(new Map());
  const [oldestByDevice, setOldestByDevice] = useState<Map<string, string>>(new Map());

  useEffect(() => {
    let cancelled = false;
    /* Chunked parallel fetch — the old serial for-loop made the whole
     *  Monitoring panel hitch on fleets > 20 devices while waiting for
     *  listPrefetchPending to resolve in order. Chunks of 8 keep the
     *  concurrency bounded (dev laptops throttle > 16 open sockets per
     *  origin) while cutting wall time by Nx for a 20+ device fleet. */
    const CHUNK = 8;
    async function load(): Promise<void> {
      const next = new Map<string, number>();
      const oldest = new Map<string, string>();
      for (let i = 0; i < devices.length; i += CHUNK) {
        if (cancelled) return;
        const slice = devices.slice(i, i + CHUNK);
        const results = await Promise.allSettled(
          slice.map((d) => edgeApi.listPrefetchPending(d.deviceId)
            .then((r) => ({ deviceId: d.deviceId, rows: r.rows }))));
        if (cancelled) return;
        for (const res of results) {
          if (res.status !== 'fulfilled') continue;
          const { deviceId, rows } = res.value;
          next.set(deviceId, rows.length);
          if (rows.length > 0) oldest.set(deviceId, rows[0].notifiedAt);
        }
      }
      if (!cancelled) {
        setPendingByDevice(next);
        setOldestByDevice(oldest);
      }
    }
    load().catch(() => undefined);
    return () => { cancelled = true; };
  }, [devices]);

  if (devices.length === 0) {
    return (<p className="ea-text-muted"
                 style={{ padding: 12, textAlign: 'center' }}>
      No devices enrolled.
    </p>);
  }

  return (
    <div className="ea-table-wrap">
      <table className="ea-table ea-table--dense ea-table--nowrap"
             data-test="wf-monitor-prefetch">
        <thead>
          <tr>
            <th scope="col">Device</th>
            <th scope="col" className="ea-col-w-100">Pending</th>
            <th scope="col" className="ea-col-w-160">Longest handoff wait</th>
            <th scope="col" className="ea-col-w-140">Offline cache</th>
          </tr>
        </thead>
        <tbody>
          {devices.map((d) => {
            const pending = pendingByDevice.get(d.deviceId) ?? 0;
            const oldest = oldestByDevice.get(d.deviceId);
            const ageMs = oldest ? Date.now() - new Date(oldest).getTime() : 0;
            const stale = ageMs > 5 * 60_000;
            return (
              <tr key={d.deviceId}
                   data-test={`wf-monitor-prefetch-${d.deviceId}`}>
                <td className="ea-fw-medium">
                  {d.displayName ?? d.deviceId.slice(0, 8)}
                </td>
                <td style={{ fontVariantNumeric: 'tabular-nums', fontWeight: 600 }}>
                  {pending}
                </td>
                <td className="ea-text-muted" title={oldest}>
                  {oldest ? fmtAgo(oldest) : '—'}
                </td>
                <td title={
                  pending === 0
                    ? 'Device has received all workflow updates for offline capture'
                    : stale
                      ? 'Device has not acknowledged pending workflow updates for over 5 minutes'
                      : 'Device is currently receiving pending workflow updates'
                }>
                  {pending === 0
                    ? <Status tone="success">Ready offline</Status>
                    : stale
                      ? <Status tone="danger">Delayed sync</Status>
                      : <Status tone="info">Updating</Status>}
                </td>
              </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}

function fmtDur(ms: number | null | undefined): string {
  if (ms == null) return '—';
  if (ms < 1000) return `${Math.round(ms)} ms`;
  if (ms < 60_000) return `${(ms / 1000).toFixed(1)} s`;
  if (ms < 3_600_000) return `${Math.round(ms / 1000 / 60)} min`;
  return `${(ms / 1000 / 60 / 60).toFixed(1)} h`;
}

interface WorkflowBreakdown {
  workflowId: string;
  workflowName: string;
  ready: number;
  blocked: number;
  oldestReady: edgeApi.WorkflowQueueRow | null;
}

interface DeviceBreakdown {
  deviceId: string | null;
  deviceName: string;
  ready: number;
  blocked: number;
  oldestReady: edgeApi.WorkflowQueueRow | null;
}

interface StepBreakdown {
  workflowId: string;
  workflowName: string;
  stepId: string;
  stepName: string;
  stepOrdinal: number;
  ready: number;
  blocked: number;
}

export function WorkflowMonitoring({ api = edgeApi }:
    WorkflowMonitoringProps = {}): JSX.Element {
  const [rows, setRows] = useState<edgeApi.WorkflowQueueRow[] | null>(null);
  const [devices, setDevices] = useState<edgeApi.EdgeDeviceRow[]>([]);
  const [metrics, setMetrics] = useState<edgeApi.WorkflowMetricsResponse | null>(null);
  const [feed, setFeed] = useState<edgeApi.WorkflowActivityFeedRow[]>([]);
  const [blockages, setBlockages] = useState<edgeApi.WorkflowBlockageRow[]>([]);
  const [issues, setIssues] = useState<edgeApi.WorkflowIssueRow[]>([]);
  const [conflicts, setConflicts] = useState<edgeApi.WorkflowConflictRow[]>([]);
  const [summary, setSummary] = useState<edgeApi.WorkflowActivitySummary | null>(null);
  const [drafts, setDrafts] = useState<edgeApi.WorkflowDraftRow[]>([]);
  type Section = 'attention' | 'activity' | 'depth' | 'performance' | 'prefetch';
  const [section, setSection] = useState<Section>('attention');
  const [err, setErr] = useState<string | null>(null);
  const [loadedAt, setLoadedAt] = useState<string | null>(null);
  const [windowHours, setWindowHours] = useState(24);

  async function reload(): Promise<void> {
    try {
      const [qRes, dRes, mRes, fRes, bRes, iRes, cRes, sRes, drRes] =
          await Promise.allSettled([
        api.workflowQueue({ allDevices: true }),
        api.listDevices(),
        api.getWorkflowMetrics(windowHours),
        api.getWorkflowActivityFeed(50),
        api.getWorkflowBlockages(),
        api.getWorkflowIssues(200),
        api.getWorkflowConflicts(200),
        api.getWorkflowActivitySummary(),
        api.getWorkflowDrafts(50),
      ]);
      if (qRes.status === 'fulfilled') setRows(qRes.value.rows);
      if (dRes.status === 'fulfilled') setDevices(dRes.value.devices ?? []);
      if (mRes.status === 'fulfilled') setMetrics(mRes.value);
      if (fRes.status === 'fulfilled') setFeed(fRes.value.rows);
      if (bRes.status === 'fulfilled') setBlockages(bRes.value.rows);
      if (iRes.status === 'fulfilled') setIssues(iRes.value.rows);
      if (cRes.status === 'fulfilled') setConflicts(cRes.value.rows);
      if (sRes.status === 'fulfilled') setSummary(sRes.value);
      if (drRes.status === 'fulfilled') setDrafts(drRes.value.rows);
      setLoadedAt(new Date().toISOString());
      setErr(null);
    } catch (e) {
      setErr(e instanceof Error ? e.message : String(e));
    }
  }
  useEffect(() => { reload().catch(() => undefined); // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [windowHours]);

  const deviceNameById = useMemo(() => {
    const m = new Map<string, string>();
    devices.forEach((d) =>
      m.set(d.deviceId, d.displayName ?? d.deviceId.slice(0, 8)));
    return m;
  }, [devices]);

  const byWorkflow = useMemo((): WorkflowBreakdown[] => {
    if (rows == null) return [];
    const m = new Map<string, WorkflowBreakdown>();
    for (const r of rows) {
      let b = m.get(r.workflowId);
      if (!b) {
        b = { workflowId: r.workflowId, workflowName: r.workflowName,
              ready: 0, blocked: 0, oldestReady: null };
        m.set(r.workflowId, b);
      }
      if (r.readiness === 'READY') {
        b.ready += 1;
        if (b.oldestReady == null
            || r.runUpdatedAt < b.oldestReady.runUpdatedAt) {
          b.oldestReady = r;
        }
      } else {
        b.blocked += 1;
      }
    }
    return [...m.values()].sort((a, b) =>
      (b.ready + b.blocked) - (a.ready + a.blocked));
  }, [rows]);

  const byDevice = useMemo((): DeviceBreakdown[] => {
    if (rows == null) return [];
    const m = new Map<string, DeviceBreakdown>();
    for (const r of rows) {
      const key = r.ownerDeviceId ?? '__any__';
      let b = m.get(key);
      if (!b) {
        const name = r.ownerDeviceId
          ? deviceNameById.get(r.ownerDeviceId) ?? r.ownerDeviceId.slice(0, 8)
          : 'Any device (pooled)';
        b = { deviceId: r.ownerDeviceId, deviceName: name,
              ready: 0, blocked: 0, oldestReady: null };
        m.set(key, b);
      }
      if (r.readiness === 'READY') {
        b.ready += 1;
        if (b.oldestReady == null
            || r.runUpdatedAt < b.oldestReady.runUpdatedAt) {
          b.oldestReady = r;
        }
      } else {
        b.blocked += 1;
      }
    }
    return [...m.values()].sort((a, b) =>
      (b.ready + b.blocked) - (a.ready + a.blocked));
  }, [rows, deviceNameById]);

  const byStep = useMemo((): StepBreakdown[] => {
    if (rows == null) return [];
    const m = new Map<string, StepBreakdown>();
    for (const r of rows) {
      const key = r.workflowId + ':' + r.stepId;
      let b = m.get(key);
      if (!b) {
        b = { workflowId: r.workflowId, workflowName: r.workflowName,
              stepId: r.stepId, stepName: r.stepName, stepOrdinal: r.stepOrdinal,
              ready: 0, blocked: 0 };
        m.set(key, b);
      }
      if (r.readiness === 'READY') b.ready += 1;
      else b.blocked += 1;
    }
    return [...m.values()].sort((a, b) => (b.ready + b.blocked) - (a.ready + a.blocked));
  }, [rows]);

  const activeDevices = useMemo(() => {
    const approved = devices.filter((d) => d.status === 'APPROVED');
    return approved.length > 0 ? approved : devices;
  }, [devices]);

  if (rows == null && err == null) {
    return <LoadingBlock testId="wf-monitor-loading" />;
  }

  const totalReady   = rows?.filter((r) => r.readiness === 'READY').length ?? 0;
  const totalBlocked = rows?.filter((r) => r.readiness === 'BLOCKED').length ?? 0;
  const now = Date.now();
  const stale = rows?.filter((r) =>
    r.readiness === 'READY'
    && now - new Date(r.runUpdatedAt).getTime() > 24 * 3600_000).length ?? 0;

  let tone: SyncStatusTone;
  let statusLabel: string;
  if (stale > 0) {
    tone = 'danger';   statusLabel = `${stale} stuck > 24 h`;
  } else if (totalReady > 20) {
    tone = 'warning';  statusLabel = `${totalReady} ready — large backlog`;
  } else if (totalReady > 0) {
    tone = 'info';     statusLabel = `${totalReady} ready to capture`;
  } else if (totalBlocked > 0) {
    tone = 'muted';    statusLabel = `${totalBlocked} blocked`;
  } else {
    tone = 'success';  statusLabel = 'All clear';
  }

  const bold = (v: string | number): JSX.Element =>
    <strong>{v}</strong>;

  const openIssuesCount = summary?.openErrorIssues ?? issues.length;
  const openConflictsCount = summary?.openConflicts ?? conflicts.length;
  const attentionBadge = (summary?.currentlyBlocked ?? blockages.length)
    + openIssuesCount + openConflictsCount;

  return (
    <div className="ea-screen" data-test="wf-monitor-root">
      <SyncStatusBar
        tone={tone}
        title="Handoff &amp; monitoring"
        statusLabel={statusLabel}
        subtitle={
          <>
            <span>{byWorkflow.length} workflow{byWorkflow.length === 1 ? '' : 's'}</span>
            <span>·</span>
            <span>{byDevice.length} active device{byDevice.length === 1 ? '' : 's'}</span>
            {loadedAt && (<>
              <span>·</span>
              <span>Updated {bold(fmtAgo(loadedAt))}</span>
            </>)}
          </>
        }
        actions={
          <>
            <Link to="/workflows/runs" className="ea-btn ea-btn--ghost ea-btn--sm">
              <UiIcon icon="activity" size={14} />
              <span>All runs</span>
            </Link>
            <button type="button" className="ea-btn ea-btn--ghost ea-btn--sm"
                     data-test="wf-monitor-refresh"
                     onClick={() => { reload().catch(() => undefined); }}>
              <UiIcon icon="refresh" size={14} />
              <span>Refresh</span>
            </button>
          </>
        }
      />

      {err && (
        <ErrorBlock title="Could not load monitoring data"
                     testId="wf-monitor-error">{err}</ErrorBlock>
      )}

      {/* ── Native DER Horizontal Tab Bar ── */}
      <div className="ea-tabs" role="tablist" aria-label="Monitoring sections"
           data-test="wf-monitor-split" style={{ marginBottom: 16 }}>
        {([
          { id: 'attention',   label: attentionBadge > 0 ? `Attention (${attentionBadge})` : 'Attention' },
          { id: 'activity',    label: 'Activity' },
          { id: 'depth',       label: 'Queue depth' },
          { id: 'performance', label: 'Turnaround' },
          { id: 'prefetch',    label: 'Offline sync' },
        ] as { id: Section; label: string }[]).map((t) => {
          const active = section === t.id;
          return (
            <button key={t.id} type="button" role="tab"
                     aria-selected={active}
                     className={'ea-tab' + (active ? ' ea-tab--active' : '')}
                     data-test={`wf-monitor-nav-${t.id}`}
                     onClick={() => setSection(t.id)}>
              {t.label}
            </button>
          );
        })}
      </div>

      <div className="ea-wf-monitor-panels">

      <div hidden={section !== 'attention'}>
      <Panel title="Blockages — review and troubleshoot"
             action={blockages.length > 0
               ? <span className="ea-text-muted ea-text-xs">
                   {blockages.length} step{blockages.length === 1 ? '' : 's'} waiting
                 </span>
               : undefined}>
        <div className="ea-table-wrap">
          <table className="ea-table ea-table--dense ea-table--nowrap"
                 data-test="wf-monitor-blockages">
            <thead>
              <tr>
                <th scope="col">Blocked step</th>
                <th scope="col">Run</th>
                <th scope="col">Blocked by</th>
                <th scope="col" className="ea-col-w-110">Since</th>
              </tr>
            </thead>
            <tbody>
              {blockages.length === 0 ? (
                <tr><td colSpan={4} className="ea-text-muted"
                         style={{ textAlign: 'center', padding: 16 }}>
                  No steps are currently blocked.
                </td></tr>
              ) : blockages.map((b) => (
                <tr key={b.runId + ':' + b.stepId}
                     data-test={`wf-monitor-blocked-${b.stepId}`}>
                  <td className="ea-fw-medium">
                    {b.stepName ?? '—'}
                    <div className="ea-text-muted ea-text-xs">
                      <Link to={`/workflows/${b.workflowId}`}>{b.workflowName ?? '—'}</Link>
                    </div>
                  </td>
                  <td className="ea-mono ea-text-xs">
                    <Link to={`/workflows/monitoring/runs/${b.runId}`}>
                      {b.businessKey}
                    </Link>
                  </td>
                  <td>
                    {b.blockedBy.length === 0
                      ? <span className="ea-text-muted">—</span>
                      : b.blockedBy.map((p) => p.stepName ?? p.stepId.slice(0, 8)).join(', ')}
                  </td>
                  <td className="ea-text-muted" title={b.blockedSince}>
                    {fmtAgo(b.blockedSince)}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </Panel>

      <Panel title="Open issues"
             action={issues.length > 0
               ? <span className="ea-text-muted ea-text-xs">
                   {issues.length} issue{issues.length === 1 ? '' : 's'}
                 </span>
               : undefined}>
        <div className="ea-table-wrap">
          <table className="ea-table ea-table--dense ea-table--nowrap"
                 data-test="wf-monitor-issues">
            <thead>
              <tr>
                <th scope="col" className="ea-col-w-90">Severity</th>
                <th scope="col">Message</th>
                <th scope="col">Step · workflow</th>
                <th scope="col" className="ea-col-w-110">Field</th>
                <th scope="col" className="ea-col-w-110">Detected</th>
              </tr>
            </thead>
            <tbody>
              {issues.length === 0 ? (
                <tr><td colSpan={5} className="ea-text-muted"
                         style={{ textAlign: 'center', padding: 16 }}>
                  No open validation issues.
                </td></tr>
              ) : issues.slice(0, 10).map((i) => (
                <tr key={i.issueId}
                     data-test={`wf-monitor-issue-${i.issueId}`}>
                  <td>
                    <Status tone={i.severity === 'ERROR' ? 'danger'
                                   : i.severity === 'WARNING' ? 'warning' : 'info'}>
                      {i.severity}
                    </Status>
                  </td>
                  <td>
                    <Link to={`/workflows/monitoring/runs/${i.runId}`}>{i.message}</Link>
                  </td>
                  <td className="ea-text-muted ea-text-xs">
                    {i.stepName ?? '—'}
                    <br/>
                    <Link to={`/workflows/${i.workflowId}`}>{i.workflowName ?? '—'}</Link>
                  </td>
                  <td className="ea-text-muted ea-mono ea-text-xs">
                    {i.fieldRef ?? '—'}
                  </td>
                  <td className="ea-text-muted" title={i.detectedAt}>
                    {fmtAgo(i.detectedAt)}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </Panel>

      <Panel title="Pending conflicts"
             action={conflicts.length > 0
               ? <span className="ea-text-muted ea-text-xs">
                   {conflicts.length} conflict{conflicts.length === 1 ? '' : 's'}
                 </span>
               : undefined}>
        <div className="ea-table-wrap">
          <table className="ea-table ea-table--dense ea-table--nowrap"
                 data-test="wf-monitor-conflicts">
            <thead>
              <tr>
                <th scope="col">Workflow</th>
                <th scope="col">Run</th>
                <th scope="col" style={{ width: 170 }}>Category</th>
                <th scope="col" className="ea-col-w-110">Detected</th>
              </tr>
            </thead>
            <tbody>
              {conflicts.length === 0 ? (
                <tr><td colSpan={4} className="ea-text-muted"
                         style={{ textAlign: 'center', padding: 16 }}>
                  No pending conflicts.
                </td></tr>
              ) : conflicts.slice(0, 10).map((c) => (
                <tr key={c.conflictId}>
                  <td>
                    <Link to={`/workflows/${c.workflowId}`}>{c.workflowName ?? '—'}</Link>
                  </td>
                  <td className="ea-mono ea-text-xs">
                    <Link to={`/workflows/monitoring/runs/${c.runId}`}>
                      {c.businessKey}
                    </Link>
                  </td>
                  <td className="ea-text-muted">{c.category}</td>
                  <td className="ea-text-muted" title={c.detectedAt}>
                    {fmtAgo(c.detectedAt)}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </Panel>
      </div>

      <div hidden={section !== 'activity'}>
      <Panel title="Draft data captured so far"
             action={drafts.length > 0
               ? <span className="ea-text-muted ea-text-xs">
                   {drafts.length} contribution{drafts.length === 1 ? '' : 's'} in flight
                 </span>
               : undefined}>
        <div className="ea-table-wrap">
          <table className="ea-table ea-table--dense ea-table--nowrap"
                 data-test="wf-monitor-drafts">
            <thead>
              <tr>
                <th scope="col">Service point</th>
                <th scope="col">Run</th>
                <th scope="col" className="ea-col-w-70">Fields</th>
                <th scope="col">Captured by</th>
                <th scope="col">Payload preview</th>
                <th scope="col" className="ea-col-w-110">Captured</th>
              </tr>
            </thead>
            <tbody>
              {drafts.length === 0 ? (
                <tr><td colSpan={6} className="ea-text-muted"
                         style={{ textAlign: 'center', padding: 16 }}>
                  No in-flight contributions.
                </td></tr>
              ) : drafts.slice(0, 15).map((d) => (
                <tr key={d.contributionId}
                     data-test={`wf-monitor-draft-${d.contributionId}`}>
                  <td className="ea-fw-medium">
                    {d.stepName ?? '—'}
                    <div className="ea-text-muted ea-text-xs">
                      <Link to={`/workflows/${d.workflowId}`}>{d.workflowName ?? '—'}</Link>
                    </div>
                  </td>
                  <td className="ea-mono ea-text-xs">
                    <Link to={`/workflows/monitoring/runs/${d.runId}`}>
                      {d.businessKey}
                    </Link>
                  </td>
                  <td style={{ fontVariantNumeric: 'tabular-nums', fontWeight: 600 }}>
                    {d.fieldCount}
                  </td>
                  <td className="ea-text-muted">
                    {d.submittedDeviceName ?? (d.submittedDeviceId
                      ? d.submittedDeviceId.slice(0, 8) : '—')}
                  </td>
                  <td className="ea-text-muted ea-mono"
                      style={{ fontSize: 'var(--fs-xs)', maxWidth: 360,
                               overflow: 'hidden', textOverflow: 'ellipsis',
                               whiteSpace: 'nowrap' }}
                      title={d.preview}>
                    {d.preview}
                  </td>
                  <td className="ea-text-muted" title={d.submittedAt}>
                    {fmtAgo(d.submittedAt)}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </Panel>

      <Panel title="Recent activity">
        <div className="ea-table-wrap">
          <table className="ea-table ea-table--dense ea-table--nowrap"
                 data-test="wf-monitor-feed">
            <thead>
              <tr>
                <th scope="col" className="ea-col-w-110">Event</th>
                <th scope="col">Step · workflow</th>
                <th scope="col">Device</th>
                <th scope="col" className="ea-col-w-110">When</th>
              </tr>
            </thead>
            <tbody>
              {feed.length === 0 ? (
                <tr><td colSpan={4} className="ea-text-muted"
                         style={{ textAlign: 'center', padding: 16 }}>
                  No recent activity.
                </td></tr>
              ) : feed.slice(0, 20).map((f) => (
                <tr key={f.transitionId}>
                  <td>
                    <Status tone={f.toState === 'COMPLETE' ? 'success'
                                   : f.toState === 'READY' ? 'info'
                                   : f.toState === 'BLOCKED' ? 'muted' : 'info'}>
                      {f.toState}
                    </Status>
                  </td>
                  <td>
                    <span className="ea-fw-medium">{f.stepName ?? '—'}</span>
                    <div className="ea-text-muted ea-text-xs">
                      <Link to={`/workflows/${f.workflowId}`}>{f.workflowName ?? '—'}</Link>
                      {' · '}
                      <Link to={`/workflows/monitoring/runs/${f.runId}`}
                             className="ea-mono">{f.businessKey}</Link>
                    </div>
                  </td>
                  <td className="ea-text-muted">
                    {f.actorDeviceName ?? (f.actorDeviceId
                      ? f.actorDeviceId.slice(0, 8) : '—')}
                  </td>
                  <td className="ea-text-muted" title={f.transitionedAt}>
                    {fmtAgo(f.transitionedAt)}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </Panel>
      </div>

      <div hidden={section !== 'depth'}>
      <Panel title="By workflow"
             action={undefined}>
        <div className="ea-table-wrap">
          <table className="ea-table ea-table--dense ea-table--nowrap"
                 data-test="wf-monitor-by-workflow">
            <thead>
              <tr>
                <th scope="col">Workflow</th>
                <th scope="col" className="ea-col-w-80">Ready</th>
                <th scope="col" className="ea-col-w-80">Blocked</th>
                <th scope="col" className="ea-col-w-180">Oldest ready step</th>
                <th scope="col" className="ea-col-w-90">Age</th>
              </tr>
            </thead>
            <tbody>
              {byWorkflow.length === 0 ? (
                <tr><td colSpan={5} className="ea-text-muted"
                         style={{ textAlign: 'center', padding: 16 }}>
                  No pending work.
                </td></tr>
              ) : byWorkflow.map((b) => (
                <tr key={b.workflowId}
                     data-test={`wf-monitor-wf-${b.workflowId}`}>
                  <td className="ea-fw-medium">
                    <Link to={`/workflows/${b.workflowId}`}>{b.workflowName}</Link>
                  </td>
                  <td style={{ fontVariantNumeric: 'tabular-nums', fontWeight: 600 }}>
                    {b.ready}
                  </td>
                  <td className="ea-text-muted"
                      style={{ fontVariantNumeric: 'tabular-nums' }}>
                    {b.blocked}
                  </td>
                  <td className="ea-text-muted">
                    {b.oldestReady?.stepName ?? '—'}
                  </td>
                  <td className="ea-text-muted"
                      title={b.oldestReady?.runUpdatedAt ?? undefined}>
                    {b.oldestReady ? fmtAgo(b.oldestReady.runUpdatedAt) : '—'}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </Panel>

      <Panel title="By owner device"
             action={undefined}>
        <div className="ea-table-wrap">
          <table className="ea-table ea-table--dense ea-table--nowrap"
                 data-test="wf-monitor-by-device">
            <thead>
              <tr>
                <th scope="col">Device</th>
                <th scope="col" className="ea-col-w-80">Ready</th>
                <th scope="col" className="ea-col-w-80">Blocked</th>
                <th scope="col" className="ea-col-w-180">Oldest ready step</th>
                <th scope="col" className="ea-col-w-90">Age</th>
              </tr>
            </thead>
            <tbody>
              {byDevice.length === 0 ? (
                <tr><td colSpan={5} className="ea-text-muted"
                         style={{ textAlign: 'center', padding: 16 }}>
                  No pending work.
                </td></tr>
              ) : byDevice.map((b) => {
                const now2 = Date.now();
                const ageMs = b.oldestReady
                  ? now2 - new Date(b.oldestReady.runUpdatedAt).getTime()
                  : 0;
                const warnStale = ageMs > 24 * 3600_000;
                return (
                  <tr key={b.deviceId ?? '__any__'}
                       data-test={`wf-monitor-dev-${b.deviceId ?? 'any'}`}>
                    <td className="ea-fw-medium">
                      {b.deviceName}
                      {b.deviceId == null && (
                        <>  <Status tone="muted">pooled</Status></>
                      )}
                    </td>
                    <td style={{ fontVariantNumeric: 'tabular-nums', fontWeight: 600 }}>
                      {b.ready}
                    </td>
                    <td className="ea-text-muted"
                        style={{ fontVariantNumeric: 'tabular-nums' }}>
                      {b.blocked}
                    </td>
                    <td className="ea-text-muted">
                      {b.oldestReady?.stepName ?? '—'}
                      {warnStale && (
                        <>  <Status tone="danger">stuck</Status></>
                      )}
                    </td>
                    <td className="ea-text-muted"
                        title={b.oldestReady?.runUpdatedAt ?? undefined}>
                      {b.oldestReady ? fmtAgo(b.oldestReady.runUpdatedAt) : '—'}
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      </Panel>
      </div>

      <div hidden={section !== 'performance'}>
      <Panel title={`Turnaround percentiles · last ${windowHours} h`}
             action={
               <select className="ea-input ea-input--sm"
                        data-test="wf-monitor-window"
                        value={windowHours}
                        onChange={(e) => setWindowHours(Number(e.target.value))}>
                 <option value={1}>1 h</option>
                 <option value={6}>6 h</option>
                 <option value={24}>24 h</option>
                 <option value={168}>7 days</option>
                 <option value={720}>30 days</option>
               </select>
             }>
        <div className="ea-table-wrap">
          <table className="ea-table ea-table--dense ea-table--nowrap"
                 data-test="wf-monitor-turnaround">
            <thead>
              <tr>
                <th scope="col">Service point</th>
                <th scope="col">Workflow</th>
                <th scope="col" className="ea-col-w-80">Completed</th>
                <th scope="col" className="ea-col-w-80">p50</th>
                <th scope="col" className="ea-col-w-80">p95</th>
                <th scope="col" className="ea-col-w-80">Max</th>
              </tr>
            </thead>
            <tbody>
              {(metrics?.perStep ?? []).length === 0 ? (
                <tr><td colSpan={6} className="ea-text-muted"
                         style={{ textAlign: 'center', padding: 16 }}>
                  No completed steps in the selected window.
                </td></tr>
              ) : (metrics?.perStep ?? [])
                  .slice()
                  .sort((a, b) => (b.turnaroundP95Ms ?? 0) - (a.turnaroundP95Ms ?? 0))
                  .slice(0, 12)
                  .map((s) => (
                <tr key={s.workflowId + s.stepId}
                     data-test={`wf-monitor-ta-${s.stepId}`}>
                  <td className="ea-fw-medium">{s.stepName ?? '—'}</td>
                  <td className="ea-text-muted">
                    <Link to={`/workflows/${s.workflowId}`}>{s.workflowName ?? '—'}</Link>
                  </td>
                  <td style={{ fontVariantNumeric: 'tabular-nums', fontWeight: 600 }}>
                    {s.completedCount}
                  </td>
                  <td className="ea-text-muted">{fmtDur(s.turnaroundP50Ms)}</td>
                  <td className="ea-text-muted">{fmtDur(s.turnaroundP95Ms)}</td>
                  <td className="ea-text-muted">{fmtDur(s.turnaroundMaxMs)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </Panel>
      </div>

      <div hidden={section !== 'prefetch'}>
      <Panel title="Offline sync readiness"
             action={<span className="ea-text-xs ea-text-muted">{activeDevices.length} approved device{activeDevices.length === 1 ? '' : 's'}</span>}>
        <PrefetchReadinessTable devices={activeDevices} />
      </Panel>
      </div>

      <div hidden={section !== 'performance'}>
      <Panel title={`Device turnaround · last ${windowHours} h`}>
        <div className="ea-table-wrap">
          <table className="ea-table ea-table--dense ea-table--nowrap"
                 data-test="wf-monitor-device-turnaround">
            <thead>
              <tr>
                <th scope="col">Device</th>
                <th scope="col" className="ea-col-w-80">Completed</th>
                <th scope="col" className="ea-col-w-80">p50</th>
                <th scope="col" className="ea-col-w-80">p95</th>
              </tr>
            </thead>
            <tbody>
              {(metrics?.perDevice ?? []).length === 0 ? (
                <tr><td colSpan={4} className="ea-text-muted"
                         style={{ textAlign: 'center', padding: 16 }}>
                  No completions attributed to a device in the window.
                </td></tr>
              ) : (metrics?.perDevice ?? [])
                  .slice()
                  .sort((a, b) => (b.turnaroundP95Ms ?? 0) - (a.turnaroundP95Ms ?? 0))
                  .map((d) => (
                <tr key={d.deviceId}
                     data-test={`wf-monitor-dev-ta-${d.deviceId}`}>
                  <td className="ea-fw-medium">{d.deviceName ?? d.deviceId.slice(0, 8)}</td>
                  <td style={{ fontVariantNumeric: 'tabular-nums', fontWeight: 600 }}>
                    {d.completedCount}
                  </td>
                  <td className="ea-text-muted">{fmtDur(d.turnaroundP50Ms)}</td>
                  <td className="ea-text-muted">{fmtDur(d.turnaroundP95Ms)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </Panel>
      </div>

      <div hidden={section !== 'depth'}>
      <Panel title="Service-point pressure"
             action={undefined}>
        <div className="ea-table-wrap">
          <table className="ea-table ea-table--dense ea-table--nowrap"
                 data-test="wf-monitor-by-step">
            <thead>
              <tr>
                <th scope="col">Service point</th>
                <th scope="col">Workflow</th>
                <th scope="col" className="ea-col-w-80">Ready</th>
                <th scope="col" className="ea-col-w-80">Blocked</th>
              </tr>
            </thead>
            <tbody>
              {byStep.length === 0 ? (
                <tr><td colSpan={4} className="ea-text-muted"
                         style={{ textAlign: 'center', padding: 16 }}>
                  No pending work.
                </td></tr>
              ) : byStep.slice(0, 12).map((s) => (
                <tr key={s.workflowId + s.stepId}>
                  <td className="ea-fw-medium">{s.stepName}</td>
                  <td className="ea-text-muted">
                    <Link to={`/workflows/${s.workflowId}`}>{s.workflowName}</Link>
                  </td>
                  <td style={{ fontVariantNumeric: 'tabular-nums', fontWeight: 600 }}>
                    {s.ready}
                  </td>
                  <td className="ea-text-muted"
                      style={{ fontVariantNumeric: 'tabular-nums' }}>
                    {s.blocked}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </Panel>
      </div>

      </div>
    </div>
  );
}
