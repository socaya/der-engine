import { useEffect, useState, useSyncExternalStore } from 'react';
import { Link } from 'react-router-dom';
import * as edgeApi from '../api/edgeApi';
import { EmptyBlock, ErrorBlock, LoadingBlock } from '../components/ScreenStates';
import { UiIcon } from '../components/UiIcon';
import { Panel, SyncStatusBar, Status, confirmThenRun, describeCron } from './shared';
import { BackupTabBar } from '../components/BackupTabBar';
import { getSimulateMode, setSimulateMode, subscribeSimulateMode,
         type SimulateMode } from '../features/demo/simulateStore';

/**
 * Phase 06 Release 3 — EA-19..36 admin screens.
 *
 * Grouped by domain: recovery, backup/restore, evaluation, custom apps,
 * diagnostics, settings. Several EA-* ids share a component where the
 * server surface is naturally one.
 */

// EA-19..22 Recovery actions (re-journal / mirror reset / re-sync) -----
export function EARecoveryTools({ api = edgeApi }: {
  api?: Pick<typeof edgeApi, 'triggerJob' | 'drift' | 'listConflicts'>;
} = {}): JSX.Element {
  type RunState = 'idle' | 'running' | 'done' | 'error';
  const [status, setStatus] = useState<Record<string, RunState>>({});
  const [error, setError] = useState<string | null>(null);
  const [lastRunAt, setLastRunAt] = useState<Record<string, string>>({});

  async function run(name: string, fn: () => Promise<unknown>): Promise<void> {
    setStatus((s) => ({ ...s, [name]: 'running' }));
    setError(null);
    try {
      await fn();
      setStatus((s) => ({ ...s, [name]: 'done' }));
      setLastRunAt((s) => ({ ...s, [name]: new Date().toISOString() }));
    } catch (err) {
      setStatus((s) => ({ ...s, [name]: 'error' }));
      setError(err instanceof Error ? err.message : String(err));
    }
  }

  const toneFor = (s: RunState): 'muted' | 'info' | 'success' | 'danger' => {
    if (s === 'running') return 'info';
    if (s === 'done') return 'success';
    if (s === 'error') return 'danger';
    return 'muted';
  };
  const labelFor = (s: RunState): string => {
    if (s === 'running') return 'Running…';
    if (s === 'done') return 'Done';
    if (s === 'error') return 'Error';
    return 'Idle';
  };

  const runningCount = Object.values(status).filter((s) => s === 'running').length;
  const errorCount = Object.values(status).filter((s) => s === 'error').length;
  const tone = errorCount > 0 ? 'danger' : runningCount > 0 ? 'info' : 'muted';
  const statusLabel = runningCount > 0
    ? `${runningCount} op${runningCount === 1 ? '' : 's'} running`
    : errorCount > 0
      ? `${errorCount} op${errorCount === 1 ? '' : 's'} failed`
      : 'Idle';

  return (
    <div className="ea-screen" data-test="ea19">
      <BackupTabBar />
      <SyncStatusBar
        tone={tone}
        title="Recovery tools"
        statusLabel={statusLabel}
        actions={
          <>
            <Link to="/monitoring/health"
                  className="ea-btn ea-btn--ghost ea-btn--sm"
                  data-cross-module="System"
                  data-test="ea19-open-health">
              <UiIcon icon="health" size={14} />
              <span>System health</span>
            </Link>
            <Link to="/audit/events"
                  className="ea-btn ea-btn--ghost ea-btn--sm"
                  data-cross-module="Security &amp; Audit"
                  data-test="ea19-open-audit">
              <UiIcon icon="audit" size={14} />
              <span>Audit stream</span>
            </Link>
          </>
        }
      />

      {error && (
        <ErrorBlock title="Recovery op failed" testId="ea19-error">{error}</ErrorBlock>
      )}

      <RecoveryAction
        testIdPrefix="ea19-metadata"
        runTestId="ea19-metadata-resync"
        title="Trigger full metadata resync"
        description="Pulls the full metadata catalogue from DHIS2 and rewrites the DER mirror.  Use when drift keeps re-appearing or an upstream migration has shifted uid shapes.  Takes 30s–several minutes depending on catalogue size."
        affects={['Metadata mirror', 'Program rules', 'TEI type attributes']}
        state={status.metadata ?? 'idle'}
        lastRunAt={lastRunAt.metadata}
        toneFor={toneFor}
        labelFor={labelFor}
        onRun={() => {
          confirmThenRun(
            'Trigger a full metadata resync — DER will pause ingest + drain while the catalogue reloads.',
            () => { run('metadata', () => api.triggerJob('METADATA_SYNC_FULL'))
              .catch(() => undefined); });
        }}
      />
      <RecoveryAction
        testIdPrefix="ea19-drift"
        runTestId="ea19-drift-refresh"
        title="Re-run metadata drift"
        description="Compares the local metadata mirror against DHIS2 central and refreshes the drift report.  Usually cheap; run after a central-side change if the drift dashboard is stale."
        affects={['Drift findings', 'Drift report snapshot']}
        state={status.drift ?? 'idle'}
        lastRunAt={lastRunAt.drift}
        toneFor={toneFor}
        labelFor={labelFor}
        onRun={() => { run('drift', () => api.drift(true)).catch(() => undefined); }}
      />
      <RecoveryAction
        testIdPrefix="ea19-conflicts"
        runTestId="ea19-conflicts-refresh"
        title="Refresh conflict list"
        description="Re-reads the journal conflict queue.  Non-destructive; does not resolve or re-run any conflict.  Equivalent to a cache-refresh on the Conflicts dashboard."
        affects={['Conflict queue view (read-only)']}
        state={status.conflicts ?? 'idle'}
        lastRunAt={lastRunAt.conflicts}
        toneFor={toneFor}
        labelFor={labelFor}
        onRun={() => { run('conflicts', () => api.listConflicts()).catch(() => undefined); }}
      />
    </div>
  );
}

function RecoveryAction({ testIdPrefix, runTestId, title, description, affects, state,
                         lastRunAt, toneFor, labelFor, onRun }: {
  testIdPrefix: string;
  runTestId: string;
  title: string;
  description: string;
  affects: ReadonlyArray<string>;
  state: 'idle' | 'running' | 'done' | 'error';
  lastRunAt?: string;
  toneFor: (s: 'idle' | 'running' | 'done' | 'error')
    => 'muted' | 'info' | 'success' | 'danger';
  labelFor: (s: 'idle' | 'running' | 'done' | 'error') => string;
  onRun: () => void;
}): JSX.Element {
  return (
    <Panel
      title={title}
      action={
        <span data-test={`${testIdPrefix}-status-chip`}>
          <Status tone={toneFor(state)}>{labelFor(state)}</Status>
        </span>
      }>
      <p style={{ margin: '0 0 10px', fontSize: 14, color: 'var(--der-ink-700)',
                   lineHeight: 1.5 }}>
        {description}
      </p>
      <dl className="ea-def-list">
        <div className="ea-def-row">
          <dt>Affects</dt>
          <dd>
            {affects.map((a, i) => (
              <span key={a}>
                {i > 0 && <span className="ea-text-muted"> · </span>}
                {a}
              </span>
            ))}
          </dd>
        </div>
        {lastRunAt && (
          <div className="ea-def-row">
            <dt>Last run</dt>
            <dd className="ea-mono" data-test={`${testIdPrefix}-last-run`}>
              {lastRunAt.replace('T', ' ').slice(0, 19)}Z
            </dd>
          </div>
        )}
      </dl>
      <div style={{ marginTop: 10 }}>
        <button type="button"
                className="ea-btn ea-btn--primary ea-btn--sm"
                data-test={runTestId}
                disabled={state === 'running'}
                onClick={onRun}>
          {state === 'running' ? 'Running…' : 'Run'}
        </button>
        {/* Keep an invisible status span for the pre-existing test harness
         *  which may still query `*-status` text content. */}
        <span style={{ display: 'none' }} data-test={`${testIdPrefix}-status`}>
          {state}
        </span>
      </div>
    </Panel>
  );
}

/* EA-30 Backup catalogue + EA-31 Restore: the rich BackupList /
 * RestoreList in MoreScreens.tsx (routed at /backup and /restore)
 * are the canonical surfaces. The thin stubs that once lived here, and
 * their /backup-legacy + /restore-legacy routes, were removed as part
 * of the EA-30/31 overhaul. */

// EA-27..30 Evaluation / reports ------------------------------------
export function EAEvaluationReports({ api = edgeApi }: {
  api?: Pick<typeof edgeApi, 'listJobs' | 'workerHealth'>;
} = {}): JSX.Element {
  const [jobs, setJobs] = useState<edgeApi.JobRun[] | null>(null);
  const [worker, setWorker] = useState<edgeApi.WorkerHealth | null>(null);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    let cancelled = false;
    (async () => {
      try {
        const [j, w] = await Promise.all([api.listJobs(100), api.workerHealth()]);
        if (!cancelled) { setJobs(j); setWorker(w); }
      } catch (err) {
        if (!cancelled) setError(err instanceof Error ? err.message : String(err));
      }
    })().catch(() => undefined);
    return () => { cancelled = true; };
  }, [api]);
  if (error) return <ErrorBlock title="Reports failed" testId="ea27-error">{error}</ErrorBlock>;
  if (!jobs || !worker) return <LoadingBlock testId="ea27-loading" />;
  const totals = jobs.reduce((acc, r) => {
    acc[r.outcome] = (acc[r.outcome] ?? 0) + 1;
    return acc;
  }, {} as Record<string, number>);
  return (
    <div className="ea-screen">
      <h1 data-test="ea27-heading">Evaluation reports</h1>
      <p className="ea-text-sm">
        <Link to="/reports/operational"
               className="ea-link-btn"
               data-test="ea27-ops-report-link">
          Operational report (local vs. central-confirmed) →
        </Link>
      </p>
      <section>
        <h2>Job outcomes (last {jobs.length})</h2>
        <ul data-test="ea27-job-totals">
          {Object.entries(totals).map(([k, v]) => (
            <li key={k}>
              <span data-test={`ea27-outcome-${k}`}>{k}: {v}</span>
            </li>
          ))}
        </ul>
      </section>
      <section>
        <h2>Journal backlog</h2>
        <ul data-test="ea27-journal-backlog">
          {Object.entries(worker.backlog).map(([k, v]) => (
            <li key={k}>
              <span data-test={`ea27-backlog-${k}`}>{k}: {v}</span>
            </li>
          ))}
        </ul>
      </section>
    </div>
  );
}

// EA-31..34 Installed apps ---------------------------------------
export function EAAppsList({ api = edgeApi }: {
  api?: Pick<typeof edgeApi, 'listInstalledApps' | 'setAppEnabled' | 'uninstallApp'>;
} = {}): JSX.Element {
  const [rows, setRows] = useState<edgeApi.InstalledAppRow[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  async function reload(): Promise<void> {
    try { setRows(await api.listInstalledApps()); } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    }
  }
  // Why: load/reload closes over state; re-run only when api changes.
  // eslint-disable-next-line react-hooks/exhaustive-deps
  useEffect(() => { reload().catch(() => undefined); }, [api]);
  async function toggle(row: edgeApi.InstalledAppRow): Promise<void> {
    try { await api.setAppEnabled(row.appId, !row.enabled); await reload(); } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    }
  }
  async function remove(row: edgeApi.InstalledAppRow): Promise<void> {
    try { await api.uninstallApp(row.appId); await reload(); } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    }
  }
  if (error) return <ErrorBlock title="Apps failed" testId="ea31-error">{error}</ErrorBlock>;
  if (rows === null) return <LoadingBlock testId="ea31-loading" />;
  const enabled = rows.filter((r) => r.enabled).length;
  const disabled = rows.length - enabled;
  const tone: 'success' | 'info' | 'muted' = rows.length === 0
    ? 'muted'
    : disabled > 0
      ? 'info'
      : 'success';
  const statusLabel = rows.length === 0
    ? 'No installed apps'
    : `${rows.length} installed · ${enabled} enabled · ${disabled} disabled`;

  return (
    <div className="ea-screen" data-test="ea31">
      <SyncStatusBar
        tone={tone}
        title="Apps"
        statusLabel={statusLabel}
        actions={
          <>
            <span className="ea-btn ea-btn--primary ea-btn--sm ea-btn--muted"
                  aria-disabled="true"
                  data-test="ea31-install-disabled"
                  title="Install dialog — not yet available">
              <UiIcon icon="plus" size={14} />
              <span>Install app</span>
            </span>
          </>
        }
      />
      <h1 data-test="ea31-heading" className="ea-visually-hidden">Installed apps</h1>

      {rows.length === 0 ? (
        <Panel title="Apps">
          <EmptyBlock title="No installed apps" testId="ea31-empty">
            Custom DHIS2 apps appear here once their bundle has been
            uploaded through the install endpoint.  The in-UI install
            dialog is not yet wired (Phase 07); operators drop bundles
            into <code>/var/lib/der/apps</code> for now.
          </EmptyBlock>
        </Panel>
      ) : (
        <div className="ea-app-grid">
          {rows.map((r) => (
            <article key={r.appId} className="ea-app-card">
              <div className="ea-app-card-head">
                <div className="ea-app-icon" aria-hidden="true">
                  {r.displayName.slice(0, 1).toUpperCase()}
                </div>
                <div className="ea-app-ident">
                  <div className="ea-app-title" data-test={`ea31-app-${r.appId}`}>
                    {r.displayName}
                  </div>
                  <div className="ea-app-key ea-mono">{r.appKey}</div>
                </div>
                <span
                  className={'ea-chip ea-chip--' + (r.enabled ? 'success' : 'neutral')}
                  data-test={`ea31-state-${r.appId}`}
                >
                  {r.enabled ? 'enabled' : 'disabled'}
                </span>
              </div>
              <dl className="ea-app-meta">
                <dt>Version</dt><dd className="ea-mono">{r.version}</dd>
                <dt>Installed</dt><dd>{r.installedAt?.slice(0, 10) ?? '—'}</dd>
              </dl>
              <div className="ea-app-actions">
                <button
                  type="button"
                  className="ea-btn ea-btn--ghost"
                  data-test={`ea31-toggle-${r.appId}`}
                  onClick={() => { toggle(r).catch(() => undefined); }}
                >
                  {r.enabled ? 'Disable' : 'Enable'}
                </button>
                <button
                  type="button"
                  className="ea-btn ea-btn--ghost ea-btn--danger"
                  data-test={`ea31-delete-${r.appId}`}
                  onClick={() => { remove(r).catch(() => undefined); }}
                >
                  Uninstall
                </button>
              </div>
            </article>
          ))}
        </div>
      )}
    </div>
  );
}


// EA-35 Diagnostics -------------------------------------------------
/** Humanise an uptime value in seconds into Xd Yh Zm form so operators
 *  don't have to divide by 86 400 in their head. */
function formatUptime(seconds: number | null | undefined): string {
  if (seconds == null || seconds < 0) return '—';
  if (seconds < 60) return `${seconds}s`;
  const days = Math.floor(seconds / 86400);
  const hours = Math.floor((seconds % 86400) / 3600);
  const mins = Math.floor((seconds % 3600) / 60);
  const parts: string[] = [];
  if (days > 0) parts.push(`${days}d`);
  if (hours > 0) parts.push(`${hours}h`);
  if (mins > 0 || parts.length === 0) parts.push(`${mins}m`);
  return parts.join(' ');
}

export function EADiagnostics({ api = edgeApi }: {
  api?: Pick<typeof edgeApi, 'diagnostics'>;
} = {}): JSX.Element {
  const [d, setD] = useState<edgeApi.Diagnostics | null>(null);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    let cancelled = false;
    api.diagnostics()
      .then((r) => { if (!cancelled) setD(r); })
      .catch((err: unknown) => {
        if (!cancelled) setError(err instanceof Error ? err.message : String(err));
      });
    return () => { cancelled = true; };
  }, [api]);
  if (error) return <ErrorBlock title="Diagnostics check failed" testId="ea35-error">{error}</ErrorBlock>;
  if (!d) return <LoadingBlock testId="ea35-loading" />;

  const journalEntries = Object.entries(d.journalBacklog ?? {});
  const journalTotal = journalEntries.reduce((a, [, v]) => a + v, 0);
  const failedBacklog = d.journalBacklog?.FAILED ?? 0;
  const tone: 'success' | 'info' | 'warning' | 'danger' = failedBacklog > 0
    ? 'danger'
    : (d.schedulerBacklog ?? 0) > 50 || journalTotal >= 100
      ? 'warning'
      : (d.schedulerBacklog ?? 0) > 0 || journalTotal > 0
        ? 'info'
        : 'success';
  const statusLabel = failedBacklog > 0
    ? `${failedBacklog} failed operation${failedBacklog === 1 ? '' : 's'}`
    : journalTotal === 0 && (d.schedulerBacklog ?? 0) === 0
      ? 'Idle'
      : `${journalTotal} in sync queue · ${d.schedulerBacklog ?? 0} scheduled`;

  return (
    <div className="ea-screen" data-test="ea35">
      <SyncStatusBar
        tone={tone}
        title="Diagnostics"
        statusLabel={statusLabel}
        actions={
          <Link to="/support-bundle"
                className="ea-btn ea-btn--primary ea-btn--sm"
                data-test="ea35-support-bundle-link">
            <UiIcon icon="download" size={14} />
            <span>Export support bundle</span>
          </Link>
        }
      />
      <Panel title="Runtime">
        <dl className="ea-def-list" data-test="ea35-runtime">
          <div className="ea-def-row">
            <dt>Memory in use</dt>
            <dd data-test="ea35-mem" className="ea-mono">{d.memoryMb} MiB</dd>
          </div>
          <div className="ea-def-row">
            <dt>Uptime</dt>
            <dd data-test="ea35-uptime" className="ea-mono">
              {formatUptime(d.uptimeSeconds)}
            </dd>
          </div>
          <div className="ea-def-row">
            <dt>Scheduled jobs pending</dt>
            <dd data-test="ea35-scheduler">
              {(d.schedulerBacklog ?? 0) === 0
                ? <Status tone="success">0 pending</Status>
                : <Status tone={(d.schedulerBacklog ?? 0) > 50 ? 'warning' : 'info'}>
                    {d.schedulerBacklog} pending
                  </Status>}
            </dd>
          </div>
        </dl>
      </Panel>
      <Panel title={`Sync queue — ${journalTotal} item${journalTotal === 1 ? '' : 's'}`}>
        {journalEntries.length === 0 ? (
          <EmptyBlock title="Sync queue empty" testId="ea35-journal-empty">
            No pending operations in any state.
          </EmptyBlock>
        ) : (
          <div className="ea-table-wrap">
            <table className="ea-table ea-table--dense ea-table--nowrap" data-test="ea35-journal">
              <thead><tr>
                <th scope="col" className="ea-col-w-140">State</th>
                <th scope="col" className="ea-text-right">Operations</th>
              </tr></thead>
              <tbody>
                {journalEntries.map(([k, v]) => (
                  <tr key={k} data-test={`ea35-journal-${k}`}>
                    <td>
                      {k === 'FAILED'
                        ? <Status tone="danger">{k}</Status>
                        : k === 'PENDING'
                          ? <Status tone="info">{k}</Status>
                          : <Status tone="success">{k}</Status>}
                    </td>
                    <td className="ea-mono ea-text-right">{v}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Panel>
    </div>
  );
}

// EA-36 Settings ----------------------------------------------------
export function EASettings({ api = edgeApi }: {
  api?: Pick<typeof edgeApi, 'readSettings' | 'saveSettings'>;
} = {}): JSX.Element {
  const [s, setS] = useState<edgeApi.SettingsPayload | null>(null);
  const [status, setStatus] = useState<'idle' | 'saving' | 'saved' | 'error'>('idle');
  const [error, setError] = useState<string | null>(null);
  const [tab, setTab] = useState<'general' | 'advanced'>('general');
  useEffect(() => {
    let cancelled = false;
    api.readSettings()
      .then((r) => { if (!cancelled) setS(r); })
      .catch((err: unknown) => {
        if (!cancelled) setError(err instanceof Error ? err.message : String(err));
      });
    return () => { cancelled = true; };
  }, [api]);
  async function doSave(): Promise<void> {
    if (!s) return;
    setStatus('saving'); setError(null);
    try { await api.saveSettings(s); setStatus('saved'); } catch (err) {
      setStatus('error');
      setError(err instanceof Error ? err.message : String(err));
    }
  }
  if (error && !s) return <ErrorBlock title="Settings load failed" testId="ea36-error">{error}</ErrorBlock>;
  if (!s) return <LoadingBlock testId="ea36-loading" />;
  const cronEntries = Object.entries(s.cron ?? {});
  const flagEntries = Object.entries(s.featureFlags ?? {});
  const enabledFlags = flagEntries.filter(([, v]) => v).length;
  const tone: 'success' | 'info' | 'warning' | 'danger' = status === 'error'
    ? 'danger'
    : status === 'saving'
      ? 'info'
      : status === 'saved'
        ? 'success'
        : 'info';
  const statusLabel = status === 'error'
    ? 'Save failed'
    : status === 'saving'
      ? 'Saving…'
      : status === 'saved'
        ? 'Saved'
        : `${cronEntries.length} schedule${cronEntries.length === 1 ? '' : 's'} · ${enabledFlags} of ${flagEntries.length} feature${flagEntries.length === 1 ? '' : 's'} on`;

  return (
    <div className="ea-screen" data-test="ea36">
      <SyncStatusBar
        tone={tone}
        title="Settings"
        statusLabel={statusLabel}
        actions={
          <>
            <Link to="/configuration"
                  className="ea-btn ea-btn--ghost ea-btn--sm"
                  data-cross-module="Administration"
                  data-test="ea36-config-editor-link">
              <UiIcon icon="cog" size={14} />
              <span>Operational config</span>
            </Link>
            <Link to="/site/config"
                  className="ea-btn ea-btn--ghost ea-btn--sm"
                  data-cross-module="Administration"
                  data-test="ea36-site-config-link">
              <UiIcon icon="settings" size={14} />
              <span>Site config</span>
            </Link>
            <button
              type="button"
              className="ea-btn ea-btn--primary ea-btn--sm"
              data-test="ea36-save"
              disabled={status === 'saving'}
              onClick={() => { doSave().catch(() => undefined); }}
            >
              <UiIcon icon="refresh" size={14} />
              <span>{status === 'saving' ? 'Saving…' : 'Save changes'}</span>
            </button>
          </>
        }
      />
      <h1 data-test="ea36-heading" className="ea-visually-hidden">Settings</h1>

      {status === 'saved' && (
        <div className="ea-callout ea-callout--success"
             data-test="ea36-saved" role="status">Settings saved.</div>
      )}
      {status === 'error' && error && (
        <ErrorBlock title="Save failed" testId="ea36-save-error">{error}</ErrorBlock>
      )}

      <nav className="ea-section-tabs" role="tablist" aria-label="Settings sections">
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'general'}
          data-test="settings-tab-general"
          className={'ea-section-tab' + (tab === 'general' ? ' ea-section-tab--active' : '')}
          onClick={() => setTab('general')}
        >
          <UiIcon icon="cog" size={14} />
          <span>General settings</span>
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'advanced'}
          data-test="settings-tab-advanced"
          className={'ea-section-tab' + (tab === 'advanced' ? ' ea-section-tab--active' : '')}
          onClick={() => setTab('advanced')}
        >
          <UiIcon icon="diagnostics" size={14} />
          <span>Advanced settings</span>
        </button>
      </nav>

      {tab === 'general' ? (
        <>
          <Panel title="Background schedules"
                 action={
                   <span className="ea-text-muted ea-text-xs">
                     Leave blank to use the built-in default cadence
                   </span>
                 }>
            <div className="ea-form-grid">
              {cronEntries.length === 0 && (
                <div className="ea-field-hint">No schedule overrides defined.</div>
              )}
              {cronEntries.map(([k, v]) => (
                <label key={k} className="ea-field">
                  <span className="ea-field-label">{k}</span>
                  <input
                    className="ea-input ea-mono"
                    data-test={`ea36-cron-${k}`}
                    value={v}
                    onChange={(e) => setS({
                      ...s, cron: { ...s.cron, [k]: e.target.value },
                    })}
                    placeholder="0 */5 * * * ?"
                  />
                  {v.trim() && (
                    <span className="ea-field-hint">{describeCron(v.trim())}</span>
                  )}
                </label>
              ))}
            </div>
          </Panel>

          <Panel title="Feature flags"
                 action={
                   <span className="ea-text-muted ea-text-xs">
                     {enabledFlags} / {flagEntries.length} enabled
                   </span>
                 }>
            <div className="ea-flag-list">
              {flagEntries.length === 0 && (
                <div className="ea-field-hint">No feature flags defined.</div>
              )}
              {flagEntries.map(([k, v]) => (
                <label key={k} className="ea-flag-row">
                  <input
                    type="checkbox"
                    className="ea-switch"
                    data-test={`ea36-flag-${k}`}
                    checked={v}
                    onChange={(e) => setS({
                      ...s, featureFlags: { ...s.featureFlags, [k]: e.target.checked },
                    })}
                  />
                  <span className="ea-flag-name">{k}</span>
                  {v
                    ? <Status tone="success">On</Status>
                    : <Status tone="muted">Off</Status>}
                </label>
              ))}
            </div>
          </Panel>

          <Panel title="Demo &amp; evaluation simulator">
            <InternetSimulatePreference />
          </Panel>
        </>
      ) : (
        <SystemSettingsDirectory />
      )}
    </div>
  );
}

const SETTINGS_DIRECTORY: ReadonlyArray<{
  category: string;
  subtitle: string;
  items: ReadonlyArray<{ to: string; title: string; desc: string }>;
}> = [
  {
    category: 'Access & Security',
    subtitle: 'Manage staff accounts, roles, permissions, and tamper-evident audit logs.',
    items: [
      { to: '/provisioning/users', title: 'Users', desc: 'Create and manage facility staff accounts and DHIS2 user mappings.' },
      { to: '/access/roles', title: 'Roles & authorities', desc: 'Configure role definitions and fine-grained DER permissions.' },
      { to: '/audit/trail', title: 'Audit log', desc: 'Review the hash-chained security and data activity trail.' },
      { to: '/audit/verify', title: 'Audit verification', desc: 'Verify cryptographic integrity of the local audit chain.' },
      { to: '/audit/events', title: 'Security events', desc: 'Inspect sign-in attempts, denials, and privilege changes.' },
      { to: '/compliance', title: 'Compliance', desc: 'Data retention policies, erasure requests, and residency rules.' },
    ],
  },
  {
    category: 'Data, Backups & Apps',
    subtitle: 'Protect local data, manage installed DHIS2 apps, and tune sync policies.',
    items: [
      { to: '/backup', title: 'Backups & restore', desc: 'Create, download, verify, and restore local DER database snapshots.' },
      { to: '/apps', title: 'Installed apps', desc: 'Install, update, and verify signed DER and DHIS2 capture apps.' },
      { to: '/sync/policy', title: 'Sync policy & schedules', desc: 'Control per-record-type sync rules, worker state, and cadence.' },
      { to: '/data/maintenance', title: 'Data maintenance', desc: 'Purge aged synced records and manage local storage.' },
    ],
  },
  {
    category: 'Network & Hardware',
    subtitle: 'Local site Wi-Fi access point, peer messaging, host health, and diagnostics.',
    items: [
      { to: '/network/access-point', title: 'Local Wi-Fi AP & network', desc: 'Configure site access point, interfaces, firewall, and DNS/mDNS.' },
      { to: '/network/messaging', title: 'Device messaging (DER-MSG)', desc: 'Inspect SSE push streams, peer relay, and CRDT message exchange.' },
      { to: '/system/hardware', title: 'Host hardware', desc: 'Monitor edge appliance thermals, UPS, watchdog, and storage.' },
      { to: '/diagnostics', title: 'Diagnostics', desc: 'Run pre-flight readiness probes and download support bundles.' },
    ],
  },
  {
    category: 'Evaluation & Site Configuration',
    subtitle: 'Research evaluation metrics, QA harnesses, and site branding.',
    items: [
      { to: '/evaluation', title: 'Evaluation reports', desc: 'View NFR benchmarks, recovery metrics, and experiment summaries.' },
      { to: '/testing', title: 'QA testing', desc: 'Run built-in verification checks and smoke suites.' },
      { to: '/settings/login', title: 'Login appearance', desc: 'Customize facility name and sign-in screen branding.' },
      { to: '/site/config', title: 'Site configuration', desc: 'Edit site-level identity, endpoints, and operational parameters.' },
    ],
  },
];

function SystemSettingsDirectory(): JSX.Element {
  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}
         data-test="ea36-advanced-tools">
      {SETTINGS_DIRECTORY.map((group) => (
        <Panel key={group.category} title={group.category}
               action={<span className="ea-text-muted ea-text-xs">{group.subtitle}</span>}>
          <div className="ea-table-wrap">
            <table className="ea-table ea-table--dense" style={{ width: '100%' }}>
              <tbody>
                {group.items.map((item) => (
                  <tr key={item.to}>
                    <td className="ea-fw-medium" style={{ width: '28%' }}>{item.title}</td>
                    <td className="ea-text-muted">{item.desc}</td>
                    <td className="ea-text-right" style={{ width: 96 }}>
                      <Link to={item.to} className="ea-link-btn ea-text-xs">
                        Open →
                      </Link>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </Panel>
      ))}
    </div>
  );
}

/** §2.3.74 — operator-controlled mode for the Internet node's
 *  simulator on the Workspace topology. Persisted locally via
 *  simulateStore; dashboard reacts live. */
function InternetSimulatePreference(): JSX.Element {
  const mode = useSyncExternalStore(subscribeSimulateMode, getSimulateMode);
  const options: Array<{ v: SimulateMode; label: string; hint: string }> = [
    { v: 'auto', label: 'Auto',
      hint: 'Simulate only when DHIS2 Central is a local URL (dev/CI).' },
    { v: 'on', label: 'Always on',
      hint: 'Always cycle the Internet state — useful for walkthroughs.' },
    { v: 'off', label: 'Off',
      hint: 'Never simulate — show the live server probe truthfully.' },
  ];
  return (
    <>
      <div className="ea-flag-list" role="radiogroup"
           aria-label="Internet simulator mode">
        {options.map((opt) => (
          <label key={opt.v} className="ea-flag-row">
            <input
              type="radio"
              name="internet-sim-mode"
              value={opt.v}
              data-test={`ea36-sim-${opt.v}`}
              checked={mode === opt.v}
              onChange={() => setSimulateMode(opt.v)}
            />
            <span className="ea-flag-name">{opt.label}</span>
            <span className="ea-field-hint" style={{ marginLeft: 8 }}>
              {opt.hint}
            </span>
          </label>
        ))}
      </div>
    </>
  );
}
