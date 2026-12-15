import { useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import * as edgeApi from '../../api/edgeApi';
import { Panel, SyncStatusBar, Status,
         type SyncStatusTone, fmtAgo } from '../shared';
import { ErrorBlock, LoadingBlock } from '../../components/ScreenStates';
import { UiIcon } from '../../components/UiIcon';

/**
 * `/admin/workflows` — Distributed Workflow Overview.
 *
 * Aligned to the DER MSc proposal architecture:
 *   1. Template partitioning bound to DHIS2 DataSets (Aggregate) & Programs (Events / Tracker)
 *   2. Multi-device / multi-user active workflow runs & stage handoff
 *   3. Progressive validation, conflict-aware resolution & approval gates
 *   4. Compilation into DHIS2-compliant payloads queued for Central sync
 */

interface Counts {
  workflows: number;
  enabledWorkflows: number;
  queueReady: number;
  queueBlocked: number;
  approvals: number;
  referrals: number;
  completed24h: number;
  openIssues: number;
  openConflicts: number;
}

export interface WorkflowActivityProps {
  api?: Pick<typeof edgeApi, 'workflowQueue' | 'listPendingApprovals'
                               | 'listWorkflows'>
    & Partial<Pick<typeof edgeApi, 'getWorkflowActivitySummary' | 'getWorkflowDrafts'>>;
}

function dhis2TargetLabel(kind: string): { label: string; tone: 'info' | 'success' | 'muted' } {
  if (kind === 'DATA_SET') return { label: 'Aggregate DataSet', tone: 'info' };
  if (kind === 'PROGRAM') return { label: 'DHIS2 Program', tone: 'success' };
  return { label: kind, tone: 'muted' };
}

export function WorkflowActivity({ api = edgeApi }:
    WorkflowActivityProps = {}): JSX.Element {
  const [c, setC] = useState<Counts | null>(null);
  const [workflows, setWorkflows] = useState<edgeApi.CaptureWorkflowSummary[]>([]);
  const [queueRows, setQueueRows] = useState<edgeApi.WorkflowQueueRow[]>([]);
  const [drafts, setDrafts] = useState<edgeApi.WorkflowDraftRow[]>([]);
  const [err, setErr] = useState<string | null>(null);
  const [loadedAt, setLoadedAt] = useState<string | null>(null);

  async function reload(): Promise<void> {
    try {
      const [wfRes, qRes, aRes, rRes, sRes, dRes] = await Promise.allSettled([
        api.listWorkflows(),
        api.workflowQueue({ allDevices: true }),
        api.listPendingApprovals(),
        fetch('/edge-api/v1/referral/inbox?limit=500',
              { credentials: 'include', headers: { Accept: 'application/json' } })
          .then((r) => r.ok ? r.json() : { rows: [] }),
        api.getWorkflowActivitySummary
          ? api.getWorkflowActivitySummary()
          : Promise.resolve(null),
        api.getWorkflowDrafts
          ? api.getWorkflowDrafts(20)
          : Promise.resolve({ rows: [] }),
      ]);
      const next: Counts = {
        workflows: 0, enabledWorkflows: 0,
        queueReady: 0, queueBlocked: 0,
        approvals: 0, referrals: 0,
        completed24h: 0, openIssues: 0, openConflicts: 0,
      };
      if (wfRes.status === 'fulfilled') {
        setWorkflows(wfRes.value.workflows);
        next.workflows = wfRes.value.workflows.length;
        next.enabledWorkflows = wfRes.value.workflows.filter((w) => w.enabled).length;
      }
      if (qRes.status === 'fulfilled') {
        setQueueRows(qRes.value.rows);
        next.queueReady = qRes.value.rows.filter((r) => r.readiness === 'READY').length;
        next.queueBlocked = qRes.value.rows.filter((r) => r.readiness === 'BLOCKED').length;
      }
      if (aRes.status === 'fulfilled') next.approvals = aRes.value.rows.length;
      if (rRes.status === 'fulfilled') {
        const body = rRes.value as { rows?: unknown[] };
        next.referrals = body.rows?.length ?? 0;
      }
      if (sRes.status === 'fulfilled' && sRes.value) {
        next.completed24h = sRes.value.completedLast24h ?? 0;
        next.openIssues = sRes.value.openErrorIssues ?? 0;
        next.openConflicts = sRes.value.openConflicts ?? 0;
      }
      if (dRes.status === 'fulfilled' && Array.isArray(dRes.value?.rows)) {
        setDrafts(dRes.value.rows);
      }
      setC(next);
      setLoadedAt(new Date().toISOString());
      setErr(null);
    } catch (e) {
      setErr(e instanceof Error ? e.message : String(e));
    }
  }
  // Why: reload is a stable closure; run once on mount.
  // eslint-disable-next-line react-hooks/exhaustive-deps
  useEffect(() => { reload().catch(() => undefined); }, []);

  // Group live active workflow runs from the queue + drafts so operators
  // see real distributed runs in progress on the Overview.
  const activeRuns = useMemo(() => {
    const byRun = new Map<string, {
      runId: string;
      businessKey: string;
      workflowId: string;
      workflowName: string;
      readySteps: number;
      blockedSteps: number;
      contributedSteps: number;
      nextStep: string;
      updatedAt: string;
    }>();
    for (const q of queueRows) {
      const existing = byRun.get(q.runId);
      if (!existing) {
        byRun.set(q.runId, {
          runId: q.runId,
          businessKey: q.businessKey,
          workflowId: q.workflowId,
          workflowName: q.workflowName,
          readySteps: q.readiness === 'READY' ? 1 : 0,
          blockedSteps: q.readiness === 'BLOCKED' ? 1 : 0,
          contributedSteps: 0,
          nextStep: q.stepName,
          updatedAt: q.runUpdatedAt,
        });
      } else {
        if (q.readiness === 'READY') existing.readySteps += 1;
        else existing.blockedSteps += 1;
        if (q.runUpdatedAt > existing.updatedAt) existing.updatedAt = q.runUpdatedAt;
      }
    }
    for (const d of drafts) {
      const existing = byRun.get(d.runId);
      if (existing) {
        existing.contributedSteps += 1;
      } else {
        byRun.set(d.runId, {
          runId: d.runId,
          businessKey: d.businessKey,
          workflowId: d.workflowId,
          workflowName: d.workflowName ?? 'Workflow',
          readySteps: 0,
          blockedSteps: 0,
          contributedSteps: 1,
          nextStep: d.stepName ?? 'In flight',
          updatedAt: d.submittedAt,
        });
      }
    }
    return [...byRun.values()]
      .sort((a, b) => b.updatedAt.localeCompare(a.updatedAt))
      .slice(0, 8);
  }, [queueRows, drafts]);

  if (c == null && err == null) return <LoadingBlock testId="wf-activity-loading" />;

  const attention = c ? (c.approvals + c.referrals) : 0;
  const reviewTotal = c ? (c.approvals + c.openConflicts + c.openIssues) : 0;
  const waiting = c ? c.queueBlocked : 0;
  let tone: SyncStatusTone;
  let statusLabel: string;
  if (c == null) {
    tone = 'muted'; statusLabel = 'Unknown';
  } else if (attention > 0) {
    tone = 'danger'; statusLabel = `${attention} need${attention === 1 ? 's' : ''} attention`;
  } else if (c.queueReady > 0) {
    tone = 'info'; statusLabel = `${c.queueReady} ready to capture`;
  } else if (waiting > 0) {
    tone = 'muted'; statusLabel = `${waiting} blocked`;
  } else {
    tone = 'success'; statusLabel = 'All clear';
  }

  const bold = (v: string | number): JSX.Element => <strong>{v}</strong>;
  const datasetWf = workflows.filter((w) => w.boundMetadataKind === 'DATA_SET').length;
  const programWf = workflows.filter((w) => w.boundMetadataKind === 'PROGRAM').length;
  const pipelineTotal = (c?.queueReady ?? 0) + (c?.queueBlocked ?? 0) + (c?.completed24h ?? 0);

  return (
    <div className="ea-screen" data-test="wf-activity-root">
      <SyncStatusBar
        tone={tone}
        title="Workflows"
        statusLabel={statusLabel}
        subtitle={
          <>
            <span>{c?.enabledWorkflows ?? 0} of {c?.workflows ?? 0} templates active</span>
            {loadedAt && (<>
              <span>·</span>
              <span>Updated {bold(fmtAgo(loadedAt))}</span>
            </>)}
          </>
        }
        actions={
          <>
            <button type="button" className="ea-btn ea-btn--ghost ea-btn--sm"
                     data-test="wf-activity-refresh"
                     onClick={() => { reload().catch(() => undefined); }}>
              <UiIcon icon="refresh" size={14} />
              <span>Refresh</span>
            </button>
            <Link to="/workflows/new"
                   className="ea-btn ea-btn--primary ea-btn--sm"
                   data-test="wf-activity-new">
              <UiIcon icon="plus" size={14} />
              <span>New workflow</span>
            </Link>
          </>
        }
      />

      {err && (
        <ErrorBlock title="Could not load activity"
                     testId="wf-activity-error">{err}</ErrorBlock>
      )}

      {/* ── 4-Cell Institutional KPI Strip ── */}
      <div className="ea-overview-status" data-test="wf-activity-kpi-row">
        <Link to="/workflows/manage"
              className="ea-overview-status-cell ea-overview-status-cell--success"
              title="DHIS2-bound distributed workflow templates">
          <span className="ea-overview-status-glyph" aria-hidden="true">
            <UiIcon icon="metadata" size={16} />
          </span>
          <span className="ea-overview-status-label">DHIS2 templates</span>
          <span className="ea-overview-status-value">
            {c?.enabledWorkflows ?? 0} / {c?.workflows ?? 0} active
          </span>
          <span className="ea-overview-status-sub">
            {datasetWf} Aggregate · {programWf} Program
          </span>
        </Link>

        <Link to="/workflows/monitoring"
              className={'ea-overview-status-cell ea-overview-status-cell--' + ((c?.queueBlocked ?? 0) > 0 ? 'warning' : 'success')}
              title="Multi-device stage handoff readiness">
          <span className="ea-overview-status-glyph" aria-hidden="true">
            <UiIcon icon="data-queue" size={16} />
          </span>
          <span className="ea-overview-status-label">Stage handoff</span>
          <span className="ea-overview-status-value">
            {c?.queueReady ?? 0} ready
          </span>
          <span className="ea-overview-status-sub">
            {c?.queueBlocked ?? 0} blocked on predecessor · {activeRuns.length} active run{activeRuns.length === 1 ? '' : 's'}
          </span>
        </Link>

        <Link to="/workflows/runs"
              className="ea-overview-status-cell ea-overview-status-cell--success"
              title="Partial contributions and runs compiled into DHIS2 payloads">
          <span className="ea-overview-status-glyph" aria-hidden="true">
            <UiIcon icon="activity" size={16} />
          </span>
          <span className="ea-overview-status-label">DHIS2 assembly</span>
          <span className="ea-overview-status-value">
            {c?.completed24h ?? 0} compiled (24h)
          </span>
          <span className="ea-overview-status-sub">
            {drafts.length} in-flight contribution{drafts.length === 1 ? '' : 's'}
          </span>
        </Link>

        <Link to={c && c.approvals > 0 ? '/approvals' : '/workflows/monitoring'}
              className={'ea-overview-status-cell ea-overview-status-cell--' + (reviewTotal > 0 ? 'warning' : 'success')}
              title="Approvals, progressive validation issues, and workflow conflicts">
          <span className="ea-overview-status-glyph" aria-hidden="true">
            <UiIcon icon="attention" size={16} />
          </span>
          <span className="ea-overview-status-label">Review &amp; conflicts</span>
          <span className="ea-overview-status-value">
            {reviewTotal > 0 ? `${reviewTotal} open` : 'All clear'}
          </span>
          <span className="ea-overview-status-sub">
            {c?.approvals ?? 0} approvals · {c?.openConflicts ?? 0} conflicts · {c?.openIssues ?? 0} issues
          </span>
        </Link>
      </div>

      {/* ── Two-Column Distributed Workflow Dashboard ── */}
      <div className="ea-overview-dashboard">
        <div className="ea-overview-col">
          {/* Active Distributed Runs */}
          <Panel title="Active workflow runs &amp; stage assembly"
                 action={<Link to="/workflows/runs" className="ea-link-btn">All runs →</Link>}>
            <div className="ea-table-wrap">
              <table className="ea-table ea-table--dense ea-table--nowrap" data-test="wf-activity-active-runs">
                <thead>
                  <tr>
                    <th>Workflow · run key</th>
                    <th>Current stage</th>
                    <th className="ea-col-w-90">Ready</th>
                    <th className="ea-col-w-90">Blocked</th>
                    <th className="ea-col-w-110">Updated</th>
                  </tr>
                </thead>
                <tbody>
                  {activeRuns.length === 0 ? (
                    <tr>
                      <td colSpan={5} className="ea-text-muted"
                          style={{ textAlign: 'center', padding: 16 }}>
                        No in-flight workflow runs right now. Completed runs are compiled into DHIS2 payloads in{' '}
                        <Link to="/workflows/runs">All runs</Link> and <Link to="/data/queue">Sync queue</Link>.
                      </td>
                    </tr>
                  ) : activeRuns.map((r) => (
                    <tr key={r.runId}>
                      <td>
                        <Link to={`/workflows/monitoring/runs/${r.runId}`} className="ea-fw-medium">
                          {r.workflowName}
                        </Link>
                        <div className="ea-text-muted ea-mono ea-text-xs">{r.businessKey}</div>
                      </td>
                      <td className="ea-text-xs">{r.nextStep}</td>
                      <td className="ea-mono">{r.readySteps}</td>
                      <td className="ea-mono ea-text-muted">{r.blockedSteps > 0 ? r.blockedSteps : '—'}</td>
                      <td className="ea-text-muted" title={r.updatedAt}>{fmtAgo(r.updatedAt)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </Panel>

          {/* DHIS2-Bound Workflow Catalogue */}
          <Panel title="Workflow catalogue (DHIS2 compilation templates)"
                 action={<Link to="/workflows/manage" className="ea-link-btn">Manage →</Link>}>
            <div className="ea-table-wrap">
              <table className="ea-table ea-table--dense ea-table--nowrap" data-test="wf-activity-catalogue">
                <thead>
                  <tr>
                    <th>Workflow</th>
                    <th className="ea-col-w-160">DHIS2 target</th>
                    <th className="ea-col-w-90">Steps</th>
                    <th className="ea-col-w-100">Status</th>
                    <th className="ea-col-w-120">Updated</th>
                  </tr>
                </thead>
                <tbody>
                  {workflows.slice(0, 8).map((w) => {
                    const target = dhis2TargetLabel(w.boundMetadataKind);
                    const depsCount = w.dependencies?.length ?? 0;
                    return (
                      <tr key={w.workflowId}
                           data-test={`wf-activity-row-${w.workflowId}`}>
                        <td className="ea-fw-medium">
                          <Link to={`/workflows/${w.workflowId}`}>{w.displayName}</Link>
                          <div className="ea-text-muted ea-text-xs">
                            v{w.version}
                            {depsCount > 0 ? ` · ${depsCount} handoff rule${depsCount === 1 ? '' : 's'}` : ''}
                            {w.requiresApproval ? ' · Approval gate' : ''}
                          </div>
                        </td>
                        <td>
                          <Status tone={target.tone}>{target.label}</Status>
                          <div className="ea-text-muted ea-mono ea-text-xs" style={{ marginTop: 2 }}>
                            {w.boundMetadataKind}
                          </div>
                        </td>
                        <td className="ea-text-muted">{w.steps?.length ?? 0}</td>
                        <td>
                          <Status tone={w.enabled ? 'success' : 'muted'}>
                            {w.enabled ? 'Enabled' : 'Disabled'}
                          </Status>
                        </td>
                        <td className="ea-text-muted"
                            title={w.updatedAt}>
                          {w.updatedAt ? fmtAgo(w.updatedAt) : '—'}
                        </td>
                      </tr>
                    );
                  })}
                  {workflows.length === 0 && (
                    <tr>
                      <td colSpan={5} className="ea-text-muted"
                           style={{ textAlign: 'center', padding: 16 }}>
                        No workflows defined. Create one from the <Link to="/workflows/manage">Manage</Link> screen.
                      </td>
                    </tr>
                  )}
                </tbody>
              </table>
            </div>
          </Panel>
        </div>

        <div className="ea-overview-col">
          {/* Operational Queues */}
          <Panel title="Operational queues">
            {pipelineTotal > 0 && (
              <div style={{ marginBottom: 12 }}>
                <div className="ea-overview-segbar" role="img"
                     aria-label={`Compiled ${c?.completed24h ?? 0}, Ready ${c?.queueReady ?? 0}, Blocked ${c?.queueBlocked ?? 0}`}>
                  {(c?.completed24h ?? 0) > 0 && (
                    <div className="ea-overview-segbar-seg ea-overview-segbar-seg--success"
                         style={{ width: `${((c?.completed24h ?? 0) / pipelineTotal) * 100}%` }}
                         title={`Compiled (24h): ${c?.completed24h ?? 0}`} />
                  )}
                  {(c?.queueReady ?? 0) > 0 && (
                    <div className="ea-overview-segbar-seg ea-overview-segbar-seg--primary"
                         style={{ width: `${((c?.queueReady ?? 0) / pipelineTotal) * 100}%` }}
                         title={`Ready: ${c?.queueReady ?? 0}`} />
                  )}
                  {(c?.queueBlocked ?? 0) > 0 && (
                    <div className="ea-overview-segbar-seg ea-overview-segbar-seg--warning"
                         style={{ width: `${((c?.queueBlocked ?? 0) / pipelineTotal) * 100}%` }}
                         title={`Blocked: ${c?.queueBlocked ?? 0}`} />
                  )}
                </div>
                <div className="ea-overview-summary-caption" style={{ marginTop: 6 }}>
                  Compiled 24h {c?.completed24h ?? 0} · Ready {c?.queueReady ?? 0} · Blocked {c?.queueBlocked ?? 0}
                </div>
              </div>
            )}
            <div className="ea-table-wrap">
              <table className="ea-table ea-table--dense ea-table--nowrap"
                     data-test="wf-activity-queues">
                <thead>
                  <tr>
                    <th className="ea-col-w-32"></th>
                    <th>Queue</th>
                    <th className="ea-col-w-70">Depth</th>
                    <th className="ea-col-w-120">Status</th>
                  </tr>
                </thead>
                <tbody>
                  <QueueRow icon="data-queue" label="Capture queue — ready"
                             to="/workflows/monitoring"
                             value={c?.queueReady ?? 0}
                             status={c && c.queueReady > 0
                               ? { tone: 'info', text: 'Awaiting operator' }
                               : { tone: 'success', text: 'Drained' }} />
                  <QueueRow icon="data-queue" label="Capture queue — blocked"
                             to="/workflows/monitoring"
                             value={c?.queueBlocked ?? 0}
                             status={c && c.queueBlocked > 0
                               ? { tone: 'muted', text: 'Waiting on step' }
                               : { tone: 'success', text: 'Clear' }} />
                  <QueueRow icon="attention" label="Approvals pending"
                             to="/approvals"
                             value={c?.approvals ?? 0}
                             status={c && c.approvals > 0
                               ? { tone: 'warning', text: 'Sign-off needed' }
                               : { tone: 'success', text: 'Clear' }} />
                  <QueueRow icon="activity" label="Referrals pending intake"
                             to="/referral/inbox"
                             value={c?.referrals ?? 0}
                             status={c && c.referrals > 0
                               ? { tone: 'warning', text: 'Patients waiting' }
                               : { tone: 'success', text: 'Clear' }} />
                </tbody>
              </table>
            </div>
          </Panel>

          {/* Distributed Workflow Capabilities Quick Access */}
          <Panel title="Distributed workflow tools">
            <nav className="ea-overview-actions">
              <Link to="/workflows/manage" className="ea-overview-action">
                <span className="ea-overview-action-glyph" aria-hidden="true">
                  <UiIcon icon="metadata" size={16} />
                </span>
                <span className="ea-overview-action-body">
                  <span className="ea-overview-action-title">Workflow templates &amp; partitioning</span>
                  <span className="ea-overview-action-sub">Bind DHIS2 Datasets/Programs into multi-role steps</span>
                </span>
              </Link>
              <Link to="/workflows/peer-exchange" className="ea-overview-action">
                <span className="ea-overview-action-glyph" aria-hidden="true">
                  <UiIcon icon="peer" size={16} />
                </span>
                <span className="ea-overview-action-body">
                  <span className="ea-overview-action-title">Peer definition exchange</span>
                  <span className="ea-overview-action-sub">Share signed workflow templates across DER peers</span>
                </span>
              </Link>
              <Link to="/workflows/import-inbox" className="ea-overview-action">
                <span className="ea-overview-action-glyph" aria-hidden="true">
                  <UiIcon icon="pull" size={16} />
                </span>
                <span className="ea-overview-action-body">
                  <span className="ea-overview-action-title">Workflow import inbox</span>
                  <span className="ea-overview-action-sub">Review &amp; adopt workflow bundles from peer sites</span>
                </span>
              </Link>
              <Link to="/conflicts" className="ea-overview-action">
                <span className="ea-overview-action-glyph" aria-hidden="true">
                  <UiIcon icon="attention" size={16} />
                </span>
                <span className="ea-overview-action-body">
                  <span className="ea-overview-action-title">Conflict resolution</span>
                  <span className="ea-overview-action-sub">Resolve competing edits before DHIS2 sync</span>
                </span>
              </Link>
            </nav>
          </Panel>
        </div>
      </div>
    </div>
  );
}

function QueueRow({ icon, label, to, value, status }: {
  icon: 'data-queue' | 'attention' | 'activity';
  label: string;
  to: string;
  value: number;
  status: { tone: 'success' | 'info' | 'warning' | 'danger' | 'muted'; text: string };
}): JSX.Element {
  return (
    <tr>
      <td style={{ textAlign: 'center', color: 'var(--der-ink-500)' }} aria-hidden="true">
        <UiIcon icon={icon} size={18} />
      </td>
      <td className="ea-fw-medium">
        <Link to={to}>{label}</Link>
      </td>
      <td style={{ fontVariantNumeric: 'tabular-nums', fontWeight: 600 }}>
        {value}
      </td>
      <td>
        <Status tone={status.tone}>{status.text}</Status>
      </td>
    </tr>
  );
}
