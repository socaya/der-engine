import { useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import * as edgeApi from '../../api/edgeApi';
import {
  Dot, SyncStatusBar, type SyncStatusTone, fmtAgo,
} from '../shared';
import { ErrorBlock, LoadingBlock } from '../../components/ScreenStates';
import { UiIcon } from '../../components/UiIcon';

type Tone = 'success' | 'warning' | 'danger' | 'primary' | 'muted';
type WorkflowTab = 'templates' | 'runs' | 'queues' | 'tools';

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

/**
 * `/admin/workflows` — Compact Distributed Workflows Overview.
 *
 * Mirrors the flat 3-band DER Dashboard layout:
 *   1. Compact command header with status & quick actions
 *   2. Hairline-ruled 4-KPI summary strip
 *   3. Single-focus full-width tabbed workspace (Templates | Active runs |
 *      Queues | Tools)
 */
export function WorkflowActivity({ api = edgeApi }:
    WorkflowActivityProps = {}): JSX.Element {
  const [c, setC] = useState<Counts | null>(null);
  const [workflows, setWorkflows] = useState<edgeApi.CaptureWorkflowSummary[]>([]);
  const [queueRows, setQueueRows] = useState<edgeApi.WorkflowQueueRow[]>([]);
  const [drafts, setDrafts] = useState<edgeApi.WorkflowDraftRow[]>([]);
  const [err, setErr] = useState<string | null>(null);
  const [loadedAt, setLoadedAt] = useState<string | null>(null);
  const [tab, setTab] = useState<WorkflowTab>('templates');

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
      .sort((a, b) => b.updatedAt.localeCompare(a.updatedAt));
  }, [queueRows, drafts]);

  const sortedWorkflows = useMemo(
    () => [...workflows].sort((a, b) => (b.updatedAt ?? '').localeCompare(a.updatedAt ?? '')),
    [workflows],
  );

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

  const datasetWf = workflows.filter((w) => w.boundMetadataKind === 'DATA_SET').length;
  const programWf = workflows.filter((w) => w.boundMetadataKind === 'PROGRAM').length;
  const queueTotal = (c?.queueReady ?? 0) + (c?.queueBlocked ?? 0)
    + (c?.approvals ?? 0) + (c?.referrals ?? 0);

  const queueItems: Array<{
    key: string;
    label: string;
    to: string;
    value: number;
    tone: Tone;
    status: string;
  }> = [
    {
      key: 'ready',
      label: 'Capture queue — ready',
      to: '/workflows/monitoring',
      value: c?.queueReady ?? 0,
      tone: c && c.queueReady > 0 ? 'primary' : 'success',
      status: c && c.queueReady > 0 ? 'Awaiting operator' : 'Drained',
    },
    {
      key: 'blocked',
      label: 'Capture queue — blocked',
      to: '/workflows/monitoring',
      value: c?.queueBlocked ?? 0,
      tone: c && c.queueBlocked > 0 ? 'warning' : 'success',
      status: c && c.queueBlocked > 0 ? 'Waiting on predecessor' : 'Clear',
    },
    {
      key: 'approvals',
      label: 'Approvals pending',
      to: '/approvals',
      value: c?.approvals ?? 0,
      tone: c && c.approvals > 0 ? 'warning' : 'success',
      status: c && c.approvals > 0 ? 'Sign-off needed' : 'Clear',
    },
    {
      key: 'referrals',
      label: 'Referrals pending intake',
      to: '/referral/inbox',
      value: c?.referrals ?? 0,
      tone: c && c.referrals > 0 ? 'warning' : 'success',
      status: c && c.referrals > 0 ? 'Pending intake' : 'Clear',
    },
  ];

  const toolRows: Array<{ key: string; name: string; scope: string; to: string }> = [
    { key: 'manage', name: 'Workflow templates', scope: 'DataSet and Program step definitions', to: '/workflows/manage' },
    { key: 'monitoring', name: 'Live monitoring', scope: 'Active runs, queue depth, and handoff status', to: '/workflows/monitoring' },
    { key: 'queue', name: 'Working lists', scope: 'Ready and blocked steps across devices', to: '/workflows/queue' },
    { key: 'peer-exchange', name: 'Peer exchange', scope: 'Share signed templates with peer sites', to: '/workflows/peer-exchange' },
    { key: 'import-inbox', name: 'Import inbox', scope: 'Review workflow bundles from peers', to: '/workflows/import-inbox' },
    { key: 'conflicts', name: 'Conflict resolution', scope: 'Resolve competing edits before sync', to: '/conflicts' },
  ];

  return (
    <div className="ea-screen ea-overview" data-test="wf-activity-root">
      {/* ── Band 1: Compact Command Header ── */}
      <SyncStatusBar
        tone={tone}
        title="Workflows"
        statusLabel={statusLabel}
        subtitle={
          <>
            <span>{c?.enabledWorkflows ?? 0} of {c?.workflows ?? 0} templates active</span>
            {loadedAt && (
              <>
                <span>·</span>
                <span>Updated <strong>{fmtAgo(loadedAt)}</strong></span>
              </>
            )}
          </>
        }
        actions={
          <>
            <button
              type="button"
              className="ea-btn ea-btn--ghost ea-btn--sm"
              data-test="wf-activity-refresh"
              onClick={() => { reload().catch(() => undefined); }}
            >
              <UiIcon icon="refresh" size={14} />
              <span>Refresh</span>
            </button>
            <Link
              to="/workflows/new"
              className="ea-btn ea-btn--primary ea-btn--sm"
              data-test="wf-activity-new"
            >
              <UiIcon icon="plus" size={14} />
              <span>New workflow</span>
            </Link>
          </>
        }
      />

      {err && (
        <ErrorBlock title="Could not load activity" testId="wf-activity-error">
          {err}
        </ErrorBlock>
      )}

      {/* ── Band 2: Hairline-Ruled 4-KPI Summary Strip ── */}
      <div className="ea-dash-kpis ea-dash-kpis--4" data-test="wf-activity-kpi-row">
        <KpiCell
          label="Templates"
          value={`${c?.enabledWorkflows ?? 0} / ${c?.workflows ?? 0} active`}
          tone={(c?.enabledWorkflows ?? 0) > 0 ? 'success' : 'muted'}
          meta={`${datasetWf} aggregate · ${programWf} program`}
          to="/workflows/manage"
        />
        <KpiCell
          label="Stage handoff"
          value={`${c?.queueReady ?? 0} ready`}
          tone={(c?.queueBlocked ?? 0) > 0 ? 'warning' : 'success'}
          meta={`${c?.queueBlocked ?? 0} blocked · ${activeRuns.length} active run${activeRuns.length === 1 ? '' : 's'}`}
          to="/workflows/monitoring"
        />
        <KpiCell
          label="Compiled (24h)"
          value={`${c?.completed24h ?? 0}`}
          tone="success"
          meta={`${drafts.length} in-flight contribution${drafts.length === 1 ? '' : 's'}`}
          to="/workflows/runs"
        />
        <KpiCell
          label="Review & conflicts"
          value={reviewTotal > 0 ? `${reviewTotal} open` : 'All clear'}
          tone={reviewTotal > 0 ? 'warning' : 'success'}
          meta={`${c?.approvals ?? 0} approvals · ${c?.openConflicts ?? 0} conflicts · ${c?.openIssues ?? 0} issues`}
          to={c && c.approvals > 0 ? '/approvals' : '/workflows/monitoring'}
        />
      </div>

      {/* ── Band 3: Single-Focus Full-Width Tabbed Workspace ── */}
      <nav className="ea-dash-tabs" role="tablist" aria-label="Workflow sections">
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'templates'}
          data-test="wf-tab-templates"
          className={`ea-dash-tab${tab === 'templates' ? ' ea-dash-tab--active' : ''}`}
          onClick={() => setTab('templates')}
        >
          Templates ({workflows.length})
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'runs'}
          data-test="wf-tab-runs"
          className={`ea-dash-tab${tab === 'runs' ? ' ea-dash-tab--active' : ''}`}
          onClick={() => setTab('runs')}
        >
          Active runs ({activeRuns.length})
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'queues'}
          data-test="wf-tab-queues"
          className={`ea-dash-tab${tab === 'queues' ? ' ea-dash-tab--active' : ''}`}
          onClick={() => setTab('queues')}
        >
          Queues ({queueTotal})
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'tools'}
          data-test="wf-tab-tools"
          className={`ea-dash-tab${tab === 'tools' ? ' ea-dash-tab--active' : ''}`}
          onClick={() => setTab('tools')}
        >
          Tools
        </button>
      </nav>

      {tab === 'templates' && (
        <section className="ea-dash-section" data-test="wf-section-templates">
          <div className="ea-dash-section-bar">
            <span className="ea-text-muted ea-text-xs">
              {c?.enabledWorkflows ?? 0} enabled · {workflows.length - (c?.enabledWorkflows ?? 0)} disabled
            </span>
            <Link to="/workflows/manage" className="ea-overview-link">Manage all →</Link>
          </div>
          {sortedWorkflows.length === 0 ? (
            <p className="ea-dash-empty" data-test="wf-activity-recent">
              No workflows defined. <Link to="/workflows/new">Create one →</Link>
            </p>
          ) : (
            <table className="ea-dash-table" data-test="wf-activity-recent">
              <thead>
                <tr>
                  <th style={{ width: '36%' }}>Workflow</th>
                  <th style={{ width: '16%' }}>Target</th>
                  <th style={{ width: '10%' }}>Steps</th>
                  <th style={{ width: '14%' }}>Status</th>
                  <th style={{ width: '14%' }}>Updated</th>
                  <th style={{ width: '10%', textAlign: 'right' }} />
                </tr>
              </thead>
              <tbody>
                {sortedWorkflows.map((w) => (
                  <tr key={w.workflowId} data-test={`wf-activity-row-${w.workflowId}`}>
                    <td>
                      <Link to={`/workflows/${w.workflowId}`} className="ea-fw-medium">
                        {w.displayName}
                      </Link>
                    </td>
                    <td>{w.boundMetadataKind === 'DATA_SET' ? 'Aggregate' : 'Program'}</td>
                    <td className="ea-mono">{w.steps?.length ?? 0}</td>
                    <td>
                      <span className={`ea-dash-tone ea-dash-tone--${w.enabled ? 'success' : 'muted'}`}>
                        <Dot tone={w.enabled ? 'success' : 'muted'} />
                        {w.enabled ? 'Enabled' : 'Disabled'}
                      </span>
                    </td>
                    <td title={w.updatedAt ?? undefined}>
                      {w.updatedAt ? fmtAgo(w.updatedAt) : '—'}
                    </td>
                    <td style={{ textAlign: 'right' }}>
                      <Link to={`/workflows/${w.workflowId}`} className="ea-overview-link">
                        Edit →
                      </Link>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </section>
      )}

      {tab === 'runs' && (
        <section className="ea-dash-section" data-test="wf-section-runs">
          <div className="ea-dash-section-bar">
            <span className="ea-text-muted ea-text-xs">
              {activeRuns.length} in flight · {drafts.length} contribution{drafts.length === 1 ? '' : 's'}
            </span>
            <Link to="/workflows/runs" className="ea-overview-link">All runs →</Link>
          </div>
          {activeRuns.length === 0 ? (
            <p className="ea-dash-empty" data-test="wf-activity-active-runs">
              No active workflow runs. <Link to="/workflows/runs">View all runs →</Link>
            </p>
          ) : (
            <table className="ea-dash-table" data-test="wf-activity-active-runs">
              <thead>
                <tr>
                  <th style={{ width: '26%' }}>Workflow</th>
                  <th style={{ width: '20%' }}>Run key</th>
                  <th style={{ width: '22%' }}>Current stage</th>
                  <th style={{ width: '9%' }}>Ready</th>
                  <th style={{ width: '9%' }}>Blocked</th>
                  <th style={{ width: '14%' }}>Updated</th>
                </tr>
              </thead>
              <tbody>
                {activeRuns.map((r) => (
                  <tr key={r.runId}>
                    <td>
                      <Link to={`/workflows/monitoring/runs/${r.runId}`} className="ea-fw-medium">
                        {r.workflowName}
                      </Link>
                    </td>
                    <td className="ea-mono">{r.businessKey}</td>
                    <td>{r.nextStep}</td>
                    <td className="ea-mono">{r.readySteps}</td>
                    <td className="ea-mono">{r.blockedSteps > 0 ? r.blockedSteps : '—'}</td>
                    <td title={r.updatedAt}>{fmtAgo(r.updatedAt)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </section>
      )}

      {tab === 'queues' && (
        <section className="ea-dash-section" data-test="wf-section-queues">
          <div className="ea-dash-section-bar">
            <span className="ea-text-muted ea-text-xs">
              Compiled 24h {c?.completed24h ?? 0} · Ready {c?.queueReady ?? 0} · Blocked {c?.queueBlocked ?? 0}
            </span>
            <Link to="/workflows/monitoring" className="ea-overview-link">Live monitoring →</Link>
          </div>
          <table className="ea-dash-table" data-test="wf-activity-queues">
            <thead>
              <tr>
                <th style={{ width: '42%' }}>Queue</th>
                <th style={{ width: '14%' }}>Depth</th>
                <th style={{ width: '30%' }}>Status</th>
                <th style={{ width: '14%', textAlign: 'right' }} />
              </tr>
            </thead>
            <tbody>
              {queueItems.map((q) => (
                <tr key={q.key}>
                  <td>
                    <Link to={q.to} className="ea-fw-medium">{q.label}</Link>
                  </td>
                  <td className="ea-mono" style={{ fontWeight: 600 }}>{q.value}</td>
                  <td>
                    <span className={`ea-dash-tone ea-dash-tone--${q.tone}`}>
                      <Dot tone={q.tone === 'primary' ? 'muted' : q.tone} />
                      {q.status}
                    </span>
                  </td>
                  <td style={{ textAlign: 'right' }}>
                    <Link to={q.to} className="ea-overview-link">Open →</Link>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </section>
      )}

      {tab === 'tools' && (
        <section className="ea-dash-section" data-test="wf-section-tools">
          <table className="ea-dash-table" data-test="wf-activity-tools">
            <thead>
              <tr>
                <th style={{ width: '28%' }}>Tool</th>
                <th>Scope</th>
                <th style={{ width: '12%', textAlign: 'right' }} />
              </tr>
            </thead>
            <tbody>
              {toolRows.map((tool) => (
                <tr key={tool.key}>
                  <td>
                    <Link to={tool.to} className="ea-fw-medium">{tool.name}</Link>
                  </td>
                  <td>{tool.scope}</td>
                  <td style={{ textAlign: 'right' }}>
                    <Link to={tool.to} className="ea-overview-link">Open →</Link>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </section>
      )}
    </div>
  );
}

function KpiCell(props: {
  label: string;
  value: string;
  tone: Tone;
  meta: string;
  to: string;
}): JSX.Element {
  return (
    <Link to={props.to} className="ea-dash-kpi">
      <span className="ea-dash-kpi-label">{props.label}</span>
      <span className="ea-dash-kpi-value">
        <Dot tone={props.tone === 'primary' ? 'muted' : props.tone} />
        {props.value}
      </span>
      <span className="ea-dash-kpi-meta" title={props.meta}>{props.meta}</span>
    </Link>
  );
}
