import { useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import * as edgeApi from '../api/edgeApi';
import {
  Panel, fmtAgo, syncActivityShape, operatorState, operatorStateTone,
  SyncStatusBar, Spinner, useTriggerAndWatch, type SyncStatusTone, Status,
  useCentralReachable, entityTypeLabel,
} from './shared';
import { UiIcon } from '../components/UiIcon';
import { LoadingBlock } from '../components/ScreenStates';
import { PolicyPausedBanner } from '../components/PolicyPausedBanner';

/**
 * `/admin/sync` — Overview per DER Sync requirements §5.
 *
 * Compact status bar on top (no chunky hero card) with Pull-metadata +
 * Push-data as inline toolbar actions that run the Quartz triggers and
 * poll for completion. Recent activity feed below.
 */
export function SyncOverview(): JSX.Element {
  const [w, setW] = useState<edgeApi.WorkerHealth | null>(null);
  const [jobs, setJobs] = useState<edgeApi.JobRun[] | null>(null);
  const [stats, setStats] = useState<edgeApi.JournalStatsByType | null>(null);
  const [sysInfo, setSysInfo] = useState<edgeApi.SystemInfo | null>(null);
  const [pullCursors, setPullCursors] = useState<edgeApi.DataPullCursorRow[]>([]);

  const pull = useTriggerAndWatch();
  const pullData = useTriggerAndWatch();
  const push = useTriggerAndWatch();

  async function reload(): Promise<void> {
    const [a, b, st, si, pc] = await Promise.allSettled([
      edgeApi.workerHealth(), edgeApi.listJobs(100),
      edgeApi.journalStatsByType(), edgeApi.systemInfo(),
      edgeApi.fetchDataPullCursors ? edgeApi.fetchDataPullCursors() : Promise.resolve({ cursors: [] }),
    ]);
    if (a.status === 'fulfilled') setW(a.value);
    if (b.status === 'fulfilled') setJobs(b.value);
    if (st.status === 'fulfilled') setStats(st.value);
    if (si.status === 'fulfilled') setSysInfo(si.value);
    if (pc.status === 'fulfilled' && Array.isArray(pc.value?.cursors)) {
      setPullCursors(pc.value.cursors);
    }
  }
  useEffect(() => { reload().catch(() => undefined); }, []);

  // After a pull/push completes, reload all state so the activity
  // feed + counts reflect the new run.
  useEffect(() => {
    if (pull.state === 'done' || pull.state === 'failed') {
      reload().catch(() => undefined);
    }
  }, [pull.state]);
  useEffect(() => {
    if (pullData.state === 'done' || pullData.state === 'failed') {
      reload().catch(() => undefined);
    }
  }, [pullData.state]);
  useEffect(() => {
    if (push.state === 'done' || push.state === 'failed') {
      reload().catch(() => undefined);
    }
  }, [push.state]);

  const livePing = useCentralReachable();

  const outbox = useMemo(() => {
    const byType: Array<{
      typeKey: string;
      label: string;
      synced: number;
      waiting: number;
      attention: number;
      total: number;
    }> = [];
    let synced = 0;
    let waiting = 0;
    let retrying = 0;
    let conflicts = 0;
    let rejected = 0;
    for (const [typeKey, st] of Object.entries(stats ?? {})) {
      const s = st ?? {};
      const rowSynced = s.CENTRAL_ACCEPTED ?? 0;
      const rowWaiting = (s.PENDING ?? 0) + (s.IN_FLIGHT ?? 0) + (s.UNKNOWN_OUTCOME ?? 0);
      const rowRetry = s.RETRYABLE ?? 0;
      const rowConf = s.CONFLICT_REVIEW ?? 0;
      const rowRej = s.CENTRAL_REJECTED ?? 0;
      const rowTotal = rowSynced + rowWaiting + rowRetry + rowConf + rowRej;
      synced += rowSynced;
      waiting += rowWaiting;
      retrying += rowRetry;
      conflicts += rowConf;
      rejected += rowRej;
      if (rowTotal > 0) {
        byType.push({
          typeKey,
          label: entityTypeLabel(typeKey),
          synced: rowSynced,
          waiting: rowWaiting + rowRetry,
          attention: rowConf + rowRej,
          total: rowTotal,
        });
      }
    }
    byType.sort((a, b) => b.total - a.total);
    const total = synced + waiting + retrying + conflicts + rejected;
    const syncPct = total > 0 ? Math.round((100 * synced) / total) : null;
    return {
      synced,
      waiting,
      retrying,
      conflicts,
      rejected,
      attention: conflicts + retrying + rejected,
      total,
      syncPct,
      byType,
    };
  }, [stats]);

  const jobMetrics = useMemo(() => {
    const list = jobs ?? [];
    const ok = list.filter((j) => j.outcome === 'SUCCEEDED' || j.outcome === 'SUCCESS').length;
    const failed = list.filter((j) => j.outcome === 'FAILED').length;
    const partial = Math.max(0, list.length - ok - failed);
    const rate = list.length > 0 ? Math.round((100 * ok) / list.length) : null;
    const lastPush = list.find((j) => j.jobName === 'JOURNAL_WORKER_DRAIN') ?? null;
    const lastMeta = list.find((j) => j.jobName.includes('METADATA')) ?? null;
    const lastPull = list.find((j) => j.jobName.includes('PULL') || j.jobName.includes('INBOUND')) ?? null;
    return { total: list.length, ok, failed, partial, rate, lastPush, lastMeta, lastPull };
  }, [jobs]);

  if (!w) return <LoadingBlock testId="loading" />;

  // Prefer the live ping (polls every 15 s with 10 s server cache); fall
  // back to the compat probe cached on sysInfo while the first ping
  // response is in flight.
  const centralReachable = livePing.reachable ?? sysInfo?.dhis2?.probeReachable ?? false;
  const attentionCount = outbox.attention;
  const waitingCount = outbox.waiting;

  // Status wording aligns with docs/ui/admin-ui-terminology.md:
  //  - "Needs review" (was "Needs attention") — matches the sidebar
  //    nav label on /sync/attention so the status chip and the
  //    primary nav stop disagreeing about the same state.
  //  - "Sync service paused" (was bare "Paused") — tells the operator
  //    which service is paused, per the plan's `Worker paused` rule.
  //  - "Waiting to synchronise" — glossary status for queued items.
  let tone: SyncStatusTone;
  let statusLabel: string;
  if (!w.enabled) {
    tone = 'muted'; statusLabel = 'Sync service paused';
  } else if (!centralReachable) {
    tone = 'warning'; statusLabel = 'Central unavailable';
  } else if (attentionCount > 0) {
    tone = 'danger'; statusLabel = 'Needs review';
  } else if (waitingCount > 0) {
    tone = 'info';
    statusLabel = `${waitingCount.toLocaleString()} waiting to synchronise`;
  } else {
    tone = 'success'; statusLabel = 'Up to date';
  }

  const lastSuccess = (jobs ?? []).find((j) => j.outcome === 'SUCCEEDED' || j.outcome === 'SUCCESS');

  const pullBusy = pull.state === 'triggering' || pull.state === 'running';
  const pullDataBusy = pullData.state === 'triggering' || pullData.state === 'running';
  const pushBusy = push.state === 'triggering' || push.state === 'running';
  const pullDisabled = pullBusy || !centralReachable;
  const pullDataDisabled = pullDataBusy || !centralReachable;
  const pushDisabled = pushBusy || !centralReachable || !w.enabled;

  return (
    <div className="ea-screen" data-test="sync-hub">
      <PolicyPausedBanner />
      <SyncStatusBar
        tone={tone}
        title="Synchronisation"
        statusLabel={statusLabel}
        subtitle={
          <>
            <span>
              Last successful sync{' '}
              <strong>
                {lastSuccess ? fmtAgo(lastSuccess.startedAt) : 'never'}
              </strong>
            </span>
            <span>·</span>
            <span>
              Central DHIS2{' '}
              <strong>
                {centralReachable ? 'reachable' : 'unreachable'}
              </strong>
            </span>
            {attentionCount > 0 && (
              <>
                <span>·</span>
                <Link to="/conflicts">
                  {attentionCount} need{attentionCount === 1 ? 's' : ''} review
                </Link>
              </>
            )}
          </>
        }
        actions={
          <>
            <button type="button" className="ea-btn ea-btn--ghost ea-btn--sm"
                    data-test="sync-pull-metadata"
                    disabled={pullDisabled}
                    title={!centralReachable ? 'Central DHIS2 is unavailable' : 'Pull metadata catalogue from Central DHIS2'}
                    onClick={() => { pull.trigger('METADATA_SYNC_FULL').catch(() => undefined); }}>
              {pullBusy ? <Spinner /> : <UiIcon icon="pull" size={14} />}
              <span>{pull.state === 'running' ? 'Pulling metadata…' : 'Pull metadata'}</span>
            </button>
            <button type="button" className="ea-btn ea-btn--ghost ea-btn--sm"
                    data-test="sync-pull-data"
                    disabled={pullDataDisabled}
                    title={!centralReachable ? 'Central DHIS2 is unavailable' : 'Pull Aggregate, Events and Tracker data from Central DHIS2 (initial setup & refresh)'}
                    onClick={() => { pullData.trigger('DATA_PULL').catch(() => undefined); }}>
              {pullDataBusy ? <Spinner /> : <UiIcon icon="pull" size={14} />}
              <span>{pullData.state === 'running' ? 'Pulling data…' : 'Pull data'}</span>
            </button>
            <button type="button" className="ea-btn ea-btn--primary ea-btn--sm"
                    data-test="sync-push-data"
                    disabled={pushDisabled}
                    title={!w.enabled ? 'Sync service is paused — resume from the Worker tab'
                      : !centralReachable ? 'Central DHIS2 is unavailable' : 'Push locally captured records from DER to Central DHIS2'}
                    onClick={() => { push.trigger('JOURNAL_WORKER_DRAIN').catch(() => undefined); }}>
              {pushBusy ? <Spinner /> : <UiIcon icon="push" size={14} />}
              <span>{push.state === 'running' ? 'Pushing data…' : 'Push data'}</span>
            </button>
          </>
        }
      />

      {(pull.state !== 'idle' || pullData.state !== 'idle' || push.state !== 'idle') && (
        <div style={{ display: 'flex', flexDirection: 'column', gap: 6, marginBottom: 4 }}>
          {pull.state !== 'idle' && (
            <ProgressRow label="Pull metadata" state={pull.state} message={pull.message}
                         onDismiss={pull.state !== 'triggering' && pull.state !== 'running'
                           ? pull.reset : undefined} />
          )}
          {pullData.state !== 'idle' && (
            <ProgressRow label="Pull data" state={pullData.state} message={pullData.message}
                         onDismiss={pullData.state !== 'triggering' && pullData.state !== 'running'
                           ? pullData.reset : undefined} />
          )}
          {push.state !== 'idle' && (
            <ProgressRow label="Push data" state={push.state} message={push.message}
                         onDismiss={push.state !== 'triggering' && push.state !== 'running'
                           ? push.reset : undefined} />
          )}
        </div>
      )}

      {/* ── Live Sync KPI Strip (4 institutional DER cells) ── */}
      <div className="ea-overview-status" data-test="sync-kpi-row">
        <Link to="/data/queue"
              className={'ea-overview-status-cell ea-overview-status-cell--' + (waitingCount > 0 ? 'warning' : 'success')}
              title="Locally captured records queued for Central DHIS2">
          <span className="ea-overview-status-glyph" aria-hidden="true">
            <UiIcon icon="data-queue" size={16} />
          </span>
          <span className="ea-overview-status-label">Outbound queue</span>
          <span className="ea-overview-status-value">
            {waitingCount > 0 ? `${waitingCount.toLocaleString()} waiting` : 'Queue empty'}
          </span>
          <span className="ea-overview-status-sub">
            {outbox.retrying > 0 ? `${outbox.retrying.toLocaleString()} retrying` : 'Ready for Central sync'}
          </span>
        </Link>

        <Link to="/data/queue"
              className="ea-overview-status-cell ea-overview-status-cell--success"
              title="Records accepted by Central DHIS2">
          <span className="ea-overview-status-glyph" aria-hidden="true">
            <UiIcon icon="push" size={16} />
          </span>
          <span className="ea-overview-status-label">Synced to Central</span>
          <span className="ea-overview-status-value">
            {outbox.synced.toLocaleString()} accepted
          </span>
          <span className="ea-overview-status-sub">
            {outbox.syncPct != null
              ? `${outbox.syncPct}% of ${outbox.total.toLocaleString()} reconciled`
              : 'No journalled records yet'}
          </span>
        </Link>

        <Link to="/conflicts"
              className={'ea-overview-status-cell ea-overview-status-cell--' + (attentionCount > 0 ? 'warning' : 'success')}
              title="Conflicts and central rejections needing operator review">
          <span className="ea-overview-status-glyph" aria-hidden="true">
            <UiIcon icon="attention" size={16} />
          </span>
          <span className="ea-overview-status-label">Conflicts &amp; rejections</span>
          <span className="ea-overview-status-value">
            {attentionCount > 0 ? `${attentionCount.toLocaleString()} item${attentionCount === 1 ? '' : 's'}` : 'All clear'}
          </span>
          <span className="ea-overview-status-sub">
            {attentionCount > 0
              ? `${outbox.conflicts} conflicts · ${outbox.rejected} rejected`
              : 'No unresolved conflicts'}
          </span>
        </Link>

        <Link to="/sync/worker"
              className={'ea-overview-status-cell ea-overview-status-cell--' + (!w.enabled ? 'muted' : centralReachable ? 'success' : 'warning')}
              title="Background sync worker and WAN connectivity">
          <span className="ea-overview-status-glyph" aria-hidden="true">
            <UiIcon icon="worker" size={16} />
          </span>
          <span className="ea-overview-status-label">Sync worker &amp; WAN</span>
          <span className="ea-overview-status-value">
            {!w.enabled ? 'Stopped' : centralReachable ? 'Running' : 'Offline-first'}
          </span>
          <span className="ea-overview-status-sub">
            {w.lastTick ? `Last tick ${fmtAgo(w.lastTick)}` : 'No tick yet'} · batch {w.lastBatchSize ?? 0}
          </span>
        </Link>
      </div>

      {/* ── Outbox Breakdown & Pipeline Health Row ── */}
      <div className="ea-overview-dashboard">
        <section className="ea-overview-panel ea-overview-panel--main" data-test="sync-outbox-breakdown">
          <header className="ea-overview-panel-head">
            <h2>Outbound · Local DER → Central DHIS2</h2>
            <Link to="/data/queue?status=ALL" className="ea-overview-link">Open queue →</Link>
          </header>
          {outbox.total > 0 && (
            <div style={{ marginBottom: 14 }}>
              <div className="ea-overview-segbar" role="img"
                   aria-label={`Synced ${outbox.synced}, waiting ${waitingCount}, needs review ${attentionCount}`}>
                {outbox.synced > 0 && (
                  <div className="ea-overview-segbar-seg ea-overview-segbar-seg--success"
                       style={{ width: `${(outbox.synced / outbox.total) * 100}%` }}
                       title={`Synced: ${outbox.synced}`} />
                )}
                {waitingCount > 0 && (
                  <div className="ea-overview-segbar-seg ea-overview-segbar-seg--primary"
                       style={{ width: `${(waitingCount / outbox.total) * 100}%` }}
                       title={`Waiting: ${waitingCount}`} />
                )}
                {attentionCount > 0 && (
                  <div className="ea-overview-segbar-seg ea-overview-segbar-seg--warning"
                       style={{ width: `${(attentionCount / outbox.total) * 100}%` }}
                       title={`Needs review: ${attentionCount}`} />
                )}
              </div>
              <div className="ea-overview-summary-caption" style={{ marginTop: 6 }}>
                Synced {outbox.synced.toLocaleString()} ({outbox.syncPct ?? 0}%) · Waiting {waitingCount.toLocaleString()} · Attention {attentionCount.toLocaleString()}
              </div>
            </div>
          )}
          {outbox.byType.length === 0 ? (
            <p className="ea-overview-list-empty">No captured records in the sync journal yet.</p>
          ) : (
            <table className="ea-overview-table">
              <thead>
                <tr>
                  <th scope="col">Record type</th>
                  <th scope="col">Synced</th>
                  <th scope="col">Waiting</th>
                  <th scope="col">Attention</th>
                </tr>
              </thead>
              <tbody>
                {outbox.byType.map((row) => (
                  <tr key={row.typeKey}>
                    <td>
                      <Link to={`/data/queue?type=${encodeURIComponent(row.typeKey)}&status=ALL`}
                            className="ea-fw-medium" style={{ textDecoration: 'none', color: 'inherit' }}>
                        {row.label}
                      </Link>
                    </td>
                    <td className="ea-mono">{row.synced.toLocaleString()}</td>
                    <td className="ea-mono">{row.waiting > 0 ? row.waiting.toLocaleString() : '—'}</td>
                    <td className="ea-mono">
                      {row.attention > 0
                        ? <Status tone="warning">{row.attention.toLocaleString()}</Status>
                        : '—'}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </section>

        <section className="ea-overview-panel ea-overview-panel--summary" data-test="sync-pipeline-health">
          <header className="ea-overview-panel-head">
            <h2>Inbound · Central DHIS2 → Local DER</h2>
            <Link to="/sync/policy" className="ea-overview-link">Policy →</Link>
          </header>

          <dl className="ea-def-list" style={{ marginBottom: 12 }}>
            {(['AGGREGATE', 'EVENT', 'TRACKER'] as const).map((stream) => {
              const cursor = pullCursors.find((c) => c.entityType === stream);
              const label = stream === 'AGGREGATE' ? 'Aggregate pull'
                : stream === 'EVENT' ? 'Events pull' : 'Tracker pull';
              const target = stream === 'AGGREGATE' ? '/data/aggregate'
                : stream === 'EVENT' ? '/data/events' : '/data/tracker';
              return (
                <div key={stream} className="ea-def-row">
                  <dt>
                    <Link to={target} style={{ color: 'inherit', textDecoration: 'none' }}>{label}</Link>
                  </dt>
                  <dd className="ea-text-xs">
                    {cursor?.consecutiveFailures ? (
                      <Status tone="warning">{cursor.consecutiveFailures} failed</Status>
                    ) : cursor?.lastPulledAt ? (
                      <span>{fmtAgo(cursor.lastPulledAt)}</span>
                    ) : (
                      <span className="ea-text-muted">Not pulled yet</span>
                    )}
                  </dd>
                </div>
              );
            })}
            <div className="ea-def-row">
              <dt>Last metadata sync</dt>
              <dd className="ea-text-xs">
                {jobMetrics.lastMeta ? fmtAgo(jobMetrics.lastMeta.startedAt) : '—'}
              </dd>
            </div>
            <div className="ea-def-row">
              <dt>Last inbound pull</dt>
              <dd className="ea-text-xs">
                {jobMetrics.lastPull ? fmtAgo(jobMetrics.lastPull.startedAt) : '—'}
              </dd>
            </div>
            <div className="ea-def-row">
              <dt>Last data push</dt>
              <dd className="ea-text-xs">
                {jobMetrics.lastPush ? fmtAgo(jobMetrics.lastPush.startedAt) : '—'}
              </dd>
            </div>
          </dl>

          <div className="ea-overview-summary-row">
            <div className="ea-overview-summary-head">
              <span className="ea-overview-summary-label">Recent job reliability</span>
              <Link to="/sync/history" className="ea-overview-summary-link">History →</Link>
            </div>
            <div className="ea-overview-summary-metric">
              {jobMetrics.rate != null ? `${jobMetrics.rate}% succeeded` : 'No runs yet'}
            </div>
            {jobMetrics.total > 0 ? (
              <div className="ea-overview-segbar" role="img"
                   aria-label={`${jobMetrics.ok} succeeded, ${jobMetrics.partial} partial, ${jobMetrics.failed} failed`}>
                {jobMetrics.ok > 0 && (
                  <div className="ea-overview-segbar-seg ea-overview-segbar-seg--success"
                       style={{ width: `${(jobMetrics.ok / jobMetrics.total) * 100}%` }} />
                )}
                {jobMetrics.partial > 0 && (
                  <div className="ea-overview-segbar-seg ea-overview-segbar-seg--warning"
                       style={{ width: `${(jobMetrics.partial / jobMetrics.total) * 100}%` }} />
                )}
                {jobMetrics.failed > 0 && (
                  <div className="ea-overview-segbar-seg ea-overview-segbar-seg--danger"
                       style={{ width: `${(jobMetrics.failed / jobMetrics.total) * 100}%` }} />
                )}
              </div>
            ) : (
              <div className="ea-overview-segbar ea-overview-segbar--empty">No runs</div>
            )}
            <div className="ea-overview-summary-caption">
              {jobMetrics.ok} succeeded · {jobMetrics.failed} failed · {jobMetrics.total} total runs
            </div>
          </div>
        </section>
      </div>

      <Panel title="Recent activity"
             action={<Link to="/sync/history" className="ea-link-btn">View all history</Link>}>
        <div className="ea-table-wrap">
          <table className="ea-table ea-table--dense ea-table--nowrap">
            <thead><tr>
              <th scope="col" className="ea-col-w-32"></th>
              <th scope="col" className="ea-col-w-180">Activity</th>
              <th scope="col">Detail</th>
              <th scope="col" className="ea-col-w-90">When</th>
              <th scope="col" className="ea-col-w-110">Result</th>
            </tr></thead>
            <tbody>
              {(jobs ?? []).slice(0, 8).map((j) => {
                const shape = syncActivityShape(j.jobName, j.detail);
                const os = operatorState(j.outcome);
                return (
                  <tr key={j.runId}>
                    <td style={{ textAlign: 'center', color: 'var(--der-ink-500)' }} aria-hidden="true">
                      <UiIcon icon={shape.icon} size={18} />
                    </td>
                    <td className="ea-fw-medium">{shape.category}</td>
                    <td className="ea-text-muted">{shape.sentence}</td>
                    <td className="ea-text-muted"
                        title={j.startedAt}>{fmtAgo(j.startedAt)}</td>
                    <td>
                      <Status tone={operatorStateTone(os)}>{os}</Status>
                    </td>
                  </tr>
                );
              })}
              {(jobs ?? []).length === 0 && (
                <tr><td colSpan={5} className="ea-text-muted"
                        style={{ textAlign: 'center', padding: 16 }}>
                  No sync runs yet.
                </td></tr>
              )}
            </tbody>
          </table>
        </div>
      </Panel>
    </div>
  );
}

function ProgressRow({ label, state, message, onDismiss }: {
  label: string;
  state: 'triggering' | 'running' | 'done' | 'failed' | 'timeout';
  message: string;
  onDismiss?: () => void;
}): JSX.Element {
  const statusTone: 'success' | 'danger' | 'warning' | 'info'
    = state === 'done' ? 'success'
    : state === 'failed' ? 'danger'
    : state === 'timeout' ? 'warning'
    : 'info';
  const busy = state === 'triggering' || state === 'running';
  const chipLabel = state === 'triggering' ? 'Starting'
                  : state === 'running' ? 'Running'
                  : state === 'done' ? 'Completed'
                  : state === 'failed' ? 'Failed'
                  : 'Still running';
  return (
    <div data-test={`progress-${label.toLowerCase().replace(' ', '-')}`}
         style={{
           display: 'flex', alignItems: 'center', gap: 8,
           fontSize: 12, color: 'var(--der-ink-500)',
         }}>
      {busy && <Spinner />}
      <Status tone={statusTone}>{chipLabel}</Status>
      <strong>{label}</strong>
      <span style={{ flex: 1 }}>{message}</span>
      {onDismiss && (
        <button type="button" className="ea-link-btn ea-text-xs"
                onClick={onDismiss}>Dismiss</button>
      )}
    </div>
  );
}
