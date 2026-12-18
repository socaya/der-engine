import { useEffect, useState } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import * as edgeApi from '../../api/edgeApi';
import { Panel, fmtDate, fmtAgo, describeCron, usePaged, TablePager, SyncStatusBar, Status } from '../shared';
import { UiIcon } from '../../components/UiIcon';
import { ErrorBlock, InlineLoading, LoadingBlock } from '../../components/ScreenStates';
import { BackupTabBar } from '../../components/BackupTabBar';

function fmtBytes(bytes: number | null | undefined): string {
  if (bytes == null || bytes < 0) return '—';
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  if (bytes < 1024 * 1024 * 1024) return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
  return `${(bytes / (1024 * 1024 * 1024)).toFixed(2)} GB`;
}

const BACKUP_CRON_PRESETS: ReadonlyArray<{ label: string; cron: string }> = [
  { label: 'Daily at 02:00', cron: '0 0 2 * * ?' },
  { label: 'Every 6 hours', cron: '0 0 */6 * * ?' },
  { label: 'Every 12 hours', cron: '0 0 */12 * * ?' },
  { label: 'Weekly Sun 02:00', cron: '0 0 2 ? * SUN' },
];

/* ─── /backup ────────────────────────────────────────────────────── */
/** FR-15-07 — Backup tools: schedule + verify + runs.
 *
 *  Server-side the pieces have shipped separately over several
 *  alphas: BackupController (/edge-api/v1/backup/runs + /request),
 *  BackupPitrController (/backup/pitr/wal + /verify/*), and the
 *  BACKUP_ROUTINE_DRAIN cron driven by settings.cron['backup.rotate'].
 *
 *  This screen pulls them together into one operator surface:
 *  the current schedule, latest WAL/PITR readiness, the most-recent
 *  verification outcome, a Verify-now action, and the backup runs
 *  table. */
function archiveFileName(path: string | null | undefined): string | null {
  if (!path) return null;
  const parts = path.split(/[\\/]/);
  return parts[parts.length - 1] || null;
}

function backupTitle(r: edgeApi.BackupRow): string {
  const prefix = r.kind === 'AUDIT' ? 'Audit log backup' : 'Full database backup';
  return `${prefix} #${r.runId}`;
}

function backupStatusLabel(status: edgeApi.BackupRow['status']): string {
  if (status === 'SUCCESS') return 'Completed';
  if (status === 'FAILED') return 'Failed';
  if (status === 'RUNNING') return 'Running';
  return 'In progress';
}

export function BackupList(): JSX.Element {
  const [rows, setRows] = useState<edgeApi.BackupRow[] | null>(null);
  const [verify, setVerify] = useState<edgeApi.BackupVerifyStatus | null>(null);
  const [verifyHist, setVerifyHist] = useState<edgeApi.BackupVerifyRow[]>([]);
  const [wal, setWal] = useState<edgeApi.WalSummary | null>(null);
  const [settings, setSettings] = useState<edgeApi.SettingsPayload | null>(null);
  const [err, setErr] = useState<string | null>(null);
  const [actionMsg, setActionMsg] = useState<string | null>(null);
  const [actionErr, setActionErr] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [verifying, setVerifying] = useState(false);
  const [verifyingRunId, setVerifyingRunId] = useState<number | null>(null);
  const [showScheduleEditor, setShowScheduleEditor] = useState(false);

  async function reload(): Promise<void> {
    const [a, b, c, d, e] = await Promise.allSettled([
      edgeApi.listBackups(),
      edgeApi.backupVerifyStatus(),
      edgeApi.backupVerifyHistory(25),
      edgeApi.backupPitrWal(),
      edgeApi.readSettings(),
    ]);
    if (a.status === 'fulfilled') setRows(a.value);
    else { setErr(a.reason instanceof Error ? a.reason.message : String(a.reason)); return; }
    if (b.status === 'fulfilled') setVerify(b.value);
    if (c.status === 'fulfilled') setVerifyHist(c.value);
    if (d.status === 'fulfilled') setWal(d.value);
    if (e.status === 'fulfilled') setSettings(e.value);
  }
  useEffect(() => { reload().catch(() => undefined); }, []);

  const hasInFlight = (rows ?? []).some(
    (r) => r.status === 'REQUESTED' || r.status === 'QUEUED' || r.status === 'RUNNING',
  );
  useEffect(() => {
    if (!hasInFlight) return;
    const id = window.setInterval(() => { reload().catch(() => undefined); }, 5_000);
    return () => window.clearInterval(id);
  }, [hasInFlight]);

  async function requestBackupKind(kind: 'AUDIT' | 'FULL'): Promise<void> {
    setBusy(true); setActionMsg(null); setActionErr(null);
    try {
      const created = await edgeApi.requestBackup(kind);
      setActionMsg(`${kind === 'FULL' ? 'Full database' : 'Audit log'} backup #${created.runId} queued.`);
      await reload();
    } catch (e: unknown) {
      setActionErr(e instanceof Error ? e.message : String(e));
    } finally { setBusy(false); }
  }

  async function runVerifyNow(backupId?: number): Promise<void> {
    setVerifying(true); setVerifyingRunId(backupId ?? null);
    setActionMsg(null); setActionErr(null);
    try {
      const res = await edgeApi.backupVerifyRun(backupId);
      setActionMsg(`Integrity check finished for backup #${res.backupRunId}: ${res.outcome}.`);
      await reload();
    } catch (e: unknown) {
      setActionErr(e instanceof Error ? e.message : String(e));
      await reload().catch(() => undefined);
    } finally { setVerifying(false); setVerifyingRunId(null); }
  }

  if (err) return <ErrorBlock title="Backups failed" testId="err-backup">{err}</ErrorBlock>;
  if (!rows) return <LoadingBlock testId="loading" />;

  const succ = rows.filter((r) => r.status === 'SUCCESS').length;
  const fail = rows.filter((r) => r.status === 'FAILED').length;
  const pend = rows.filter((r) => r.status === 'QUEUED' || r.status === 'REQUESTED' || r.status === 'RUNNING').length;

  const cron = settings?.cron?.['backup.rotate'] ?? null;
  const lastSuccess = rows.find((r) => r.status === 'SUCCESS') ?? null;
  const verifyLast = verify?.lastRun ?? null;
  const verifyOk = verifyLast?.outcome === 'PASSED'
    || verifyLast?.outcome === 'SUCCESS'
    || verifyLast?.outcome === 'INTEGRITY_SUCCESS';
  const verifyTone: 'success' | 'warning' | 'danger' | 'muted' =
    !verifyLast ? 'muted'
    : verifyOk ? 'success'
    : verifyLast.outcome === 'SKIPPED' ? 'muted'
    : 'danger';

  const latestVerifyByRun = new Map<number, edgeApi.BackupVerifyRow>();
  for (const v of verifyHist) {
    if (!latestVerifyByRun.has(v.backupRunId)) {
      latestVerifyByRun.set(v.backupRunId, v);
    }
  }

  return (
    <div className="ea-screen" data-test="backup-tools">
      <BackupTabBar />
      <SyncStatusBar
        tone={fail > 0 ? 'danger' : pend > 0 ? 'warning' : succ > 0 ? 'success' : 'muted'}
        title="Backups"
        statusLabel={succ === 0 ? 'No completed backups' : `${succ} ready`}
        subtitle={
          <>
            <span>Create, download, verify, and restore local DER database backups.</span>
            {pend > 0 && (<><span>·</span><span>In progress <strong>{pend}</strong></span></>)}
            {fail > 0 && (<><span>·</span><span>Failed <strong style={{ color: 'var(--der-danger-ink)' }}>{fail}</strong></span></>)}
          </>
        }
        actions={
          <>
            <button type="button" className="ea-btn ea-btn--ghost ea-btn--sm"
                    data-test="backup-refresh"
                    onClick={() => { reload().catch(() => undefined); }}>
              <UiIcon icon="refresh" size={14} /><span>Refresh</span>
            </button>
            <button type="button" className="ea-btn ea-btn--ghost ea-btn--sm" disabled={busy}
                    data-test="backup-audit"
                    onClick={() => { requestBackupKind('AUDIT').catch(() => undefined); }}>
              <UiIcon icon="plus" size={14} /><span>Audit backup</span>
            </button>
            <button type="button" className="ea-btn ea-btn--primary ea-btn--sm" disabled={busy}
                    data-test="backup-full"
                    onClick={() => { requestBackupKind('FULL').catch(() => undefined); }}>
              <UiIcon icon="backup" size={14} /><span>Create full backup</span>
            </button>
          </>
        }
      />

      {actionMsg && (
        <div className="ea-callout ea-callout--success" role="status" data-test="backup-action-msg">
          {actionMsg}
        </div>
      )}
      {actionErr && (
        <ErrorBlock title="Backup action failed" testId="backup-action-err">{actionErr}</ErrorBlock>
      )}

      {/* Summary strip — 3 plain-English cards answering what matters most */}
      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(220px, 1fr))', gap: 12 }}>
        <Panel title="Latest backup">
          {lastSuccess ? (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 4 }}>
              <div className="ea-fw-medium">{backupTitle(lastSuccess)}</div>
              <div className="ea-text-muted ea-text-xs">
                {fmtAgo(lastSuccess.requestedAt)} · {fmtDate(lastSuccess.requestedAt)}
              </div>
              <div className="ea-text-xs ea-mono">
                {fmtBytes(lastSuccess.archiveBytes)}
                {archiveFileName(lastSuccess.archivePath) ? ` · ${archiveFileName(lastSuccess.archivePath)}` : ''}
              </div>
            </div>
          ) : (
            <div className="ea-text-muted ea-text-sm">No completed backup yet.</div>
          )}
        </Panel>

        <Panel title="Automatic schedule"
               action={
                 <button type="button"
                         className="ea-btn ea-btn--ghost ea-btn--sm"
                         data-test="backup-schedule-edit"
                         disabled={!settings}
                         onClick={() => setShowScheduleEditor((v) => !v)}>
                   {showScheduleEditor ? 'Close' : 'Change'}
                 </button>
               }>
          <div style={{ display: 'flex', flexDirection: 'column', gap: 4 }}>
            <div className="ea-fw-medium">
              {cron ? describeCron(cron) : 'Manual only (no schedule)'}
            </div>
            {cron && (
              <div className="ea-mono ea-text-xs ea-text-muted" data-test="backup-cron">
                {cron}
              </div>
            )}
          </div>
        </Panel>

        <Panel title="Restore integrity check"
               action={
                 <button type="button" className="ea-btn ea-btn--ghost ea-btn--sm"
                         disabled={verifying || !verify?.enabled || !lastSuccess}
                         data-test="verify-now"
                         title={!verify?.enabled
                           ? 'Backup verification is disabled on this server'
                           : !lastSuccess ? 'No completed backup to verify yet' : 'Test-restore the latest backup'}
                         onClick={() => { runVerifyNow(lastSuccess?.runId).catch(() => undefined); }}>
                   <UiIcon icon="refresh" size={14} />
                   <span>{verifying ? 'Checking…' : 'Verify latest'}</span>
                 </button>
               }>
          <div style={{ display: 'flex', flexDirection: 'column', gap: 4 }}>
            <div data-test="verify-last-outcome">
              <Status tone={verifyTone}>
                {!verifyLast ? 'Not yet checked' : verifyOk ? 'Verified' : verifyLast.outcome}
              </Status>
            </div>
            <div className="ea-text-muted ea-text-xs">
              {verifyLast ? `Checked ${fmtAgo(verifyLast.verifiedAt)}` : 'Run a check to prove backups can be restored.'}
            </div>
          </div>
        </Panel>
      </div>

      {showScheduleEditor && (
        <BackupScheduleEditor
          cron={cron}
          lastSuccess={lastSuccess}
          settings={settings}
          onSaved={() => { setShowScheduleEditor(false); void reload(); }}
          onCancel={() => setShowScheduleEditor(false)}
        />
      )}

      {/* Primary content: actual backups visible immediately */}
      <Panel title={`Available backups (${rows.length})`}>
        {rows.length === 0 ? (
          <p className="ea-text-muted">
            No backups have been created yet. Click <strong>Create full backup</strong> above to save a snapshot of the local DER database.
          </p>
        ) : (
          <BackupRunsTable
            rows={rows}
            latestVerifyByRun={latestVerifyByRun}
            verifyEnabled={Boolean(verify?.enabled)}
            verifyingRunId={verifyingRunId}
            onVerify={(runId) => { runVerifyNow(runId).catch(() => undefined); }}
          />
        )}
      </Panel>

      {/* Technical / DBA details tucked into a clean expandable accordion */}
      <details data-test="backup-advanced-details"
               style={{ background: 'var(--der-surface)', border: '1px solid var(--der-border)', borderRadius: 8, padding: '10px 14px' }}>
        <summary style={{ cursor: 'pointer', fontWeight: 600, fontSize: 13, color: 'var(--der-ink-700)' }}>
          Advanced recovery details (Point-in-time WAL &amp; integrity check log)
        </summary>
        <div style={{ display: 'flex', flexDirection: 'column', gap: 12, marginTop: 12 }}>
          <Panel title="Point-in-time recovery (WAL archive)"
                 action={
                   wal && <Status tone={wal.walEnabled && wal.walDirExists ? 'success' : 'muted'}>
                     {wal.walEnabled ? (wal.walDirExists ? 'Active' : 'Directory missing') : 'Disabled'}
                   </Status>
                 }>
            {!wal ? (
              <InlineLoading />
            ) : (
              <dl className="ea-def-list">
                <div className="ea-def-row"><dt>Archive folder</dt>
                  <dd className="ea-mono ea-text-xs">{wal.walDirectory}</dd></div>
                <div className="ea-def-row"><dt>Archived segments</dt>
                  <dd className="ea-mono" data-test="wal-segments">{wal.segmentCount ?? 0}</dd></div>
                <div className="ea-def-row"><dt>Earliest point</dt>
                  <dd className="ea-mono ea-text-xs">
                    {wal.earliestArchive ? fmtDate(wal.earliestArchive) : '—'}
                  </dd></div>
                <div className="ea-def-row"><dt>Latest point</dt>
                  <dd className="ea-mono ea-text-xs">
                    {wal.latestArchive ? fmtDate(wal.latestArchive) : '—'}
                  </dd></div>
              </dl>
            )}
          </Panel>

          <Panel title={`Integrity check history (${verifyHist.length})`}>
            <dl className="ea-def-list">
              <div className="ea-def-row"><dt>Verification enabled</dt>
                <dd data-test="verify-enabled">{verify?.enabled ? 'yes' : 'no'}</dd></div>
              <div className="ea-def-row"><dt>pg_restore binary</dt>
                <dd className="ea-mono ea-text-xs">
                  {verify?.pgRestore ?? <span className="ea-text-muted">not found</span>}
                </dd></div>
            </dl>
            {verifyHist.length > 0 && (
              <div className="ea-table-wrap" style={{ marginTop: 10 }}>
                <table className="ea-table ea-table--dense ea-table--nowrap" data-test="verify-history">
                  <thead><tr>
                    <th scope="col">Checked</th><th scope="col">Backup</th><th scope="col">Outcome</th>
                    <th scope="col">Duration</th><th scope="col">Notes</th>
                  </tr></thead>
                  <tbody>
                    {verifyHist.map((v) => (
                      <tr key={v.verificationId}>
                        <td className="ea-mono ea-text-xs">{fmtDate(v.verifiedAt)}</td>
                        <td className="ea-mono">#{v.backupRunId}</td>
                        <td>
                          <Status tone={
                            v.outcome === 'PASSED' || v.outcome === 'SUCCESS' || v.outcome === 'INTEGRITY_SUCCESS'
                              ? 'success'
                              : v.outcome === 'SKIPPED' ? 'muted'
                              : 'danger'}>
                            {v.outcome}
                          </Status>
                        </td>
                        <td className="ea-mono">{v.durationMs} ms</td>
                        <td className="ea-text-muted">{v.reason ?? '—'}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </Panel>
        </div>
      </details>
    </div>
  );
}

/** Inline schedule editor with plain-English presets. */
function BackupScheduleEditor(
  { cron, lastSuccess, settings, onSaved, onCancel }:
    { cron: string | null;
      lastSuccess: edgeApi.BackupRow | null;
      settings: edgeApi.SettingsPayload | null;
      onSaved: () => void;
      onCancel: () => void },
): JSX.Element {
  const [draft, setDraft] = useState(cron ?? '');
  const [saving, setSaving] = useState(false);
  const [err, setErr] = useState<string | null>(null);

  async function save(): Promise<void> {
    if (!settings) return;
    setSaving(true); setErr(null);
    try {
      await edgeApi.saveSettings({
        ...settings,
        cron: { ...settings.cron, 'backup.rotate': draft.trim() },
      });
      onSaved();
    } catch (e: unknown) {
      setErr(e instanceof Error ? e.message : String(e));
    } finally { setSaving(false); }
  }

  return (
    <Panel title="Edit automatic backup schedule">
      <div className="ea-field" style={{ margin: 0 }}>
        <span className="ea-field-label">Choose a preset or enter a custom schedule</span>
        <div style={{ display: 'flex', flexWrap: 'wrap', gap: 6, marginBottom: 8 }}>
          {BACKUP_CRON_PRESETS.map((p) => (
            <button key={p.cron}
                    type="button"
                    className={'ea-btn ea-btn--sm ' + (draft.trim() === p.cron ? 'ea-btn--primary' : 'ea-btn--ghost')}
                    onClick={() => setDraft(p.cron)}>
              {p.label}
            </button>
          ))}
        </div>
        <input type="text"
               className="ea-input ea-mono"
               data-test="backup-cron-input"
               value={draft}
               autoFocus
               onChange={(e) => setDraft(e.target.value)} />
        <span className="ea-field-hint">
          {draft.trim() ? `${describeCron(draft.trim())} · ` : ''}
          <code>seconds minutes hours day-of-month month day-of-week</code>
          {lastSuccess ? ` · Last backup ${fmtAgo(lastSuccess.requestedAt)}` : ''}
        </span>
      </div>
      {err && (
        <div className="ea-callout ea-callout--danger" role="alert"
             data-test="backup-schedule-err" style={{ marginTop: 8 }}>{err}</div>
      )}
      <div className="ea-mapping-form-actions" style={{ marginTop: 10 }}>
        <button type="button"
                className="ea-btn ea-btn--ghost ea-btn--sm"
                data-test="backup-schedule-cancel"
                disabled={saving}
                onClick={onCancel}>Cancel</button>
        <button type="button"
                className="ea-btn ea-btn--primary ea-btn--sm"
                data-test="backup-schedule-save"
                disabled={saving || draft.trim().length === 0}
                onClick={() => { void save(); }}>
          {saving ? 'Saving…' : 'Save schedule'}
        </button>
      </div>
    </Panel>
  );
}

function BackupRunsTable(
  { rows, latestVerifyByRun, verifyEnabled, verifyingRunId, onVerify }: {
    rows: ReadonlyArray<edgeApi.BackupRow>;
    latestVerifyByRun: Map<number, edgeApi.BackupVerifyRow>;
    verifyEnabled: boolean;
    verifyingRunId: number | null;
    onVerify: (runId: number) => void;
  },
): JSX.Element {
  const navigate = useNavigate();
  const paged = usePaged(rows, 25);
  return (
    <div className="ea-table-wrap">
      <table className="ea-table ea-table--dense ea-table--nowrap" data-test="backup-runs-table">
        <thead><tr>
          <th scope="col">Backup</th>
          <th scope="col" className="ea-col-w-110">Status</th>
          <th scope="col" className="ea-col-w-90">Size</th>
          <th scope="col" className="ea-col-w-120">Integrity</th>
          <th scope="col" className="ea-col-w-160">Created</th>
          <th scope="col" className="ea-text-right">Actions</th>
        </tr></thead>
        <tbody>
          {paged.rows.map((r) => {
            const ok = r.status === 'SUCCESS';
            const canDownload = ok && Boolean(r.archivePath);
            const fileName = archiveFileName(r.archivePath);
            const ver = latestVerifyByRun.get(r.runId);
            const verOk = ver && (ver.outcome === 'PASSED'
              || ver.outcome === 'SUCCESS'
              || ver.outcome === 'INTEGRITY_SUCCESS');
            return (
              <tr key={r.runId} data-test={`backup-run-${r.runId}`}>
                <td>
                  <div className="ea-fw-medium">{backupTitle(r)}</div>
                  <div className="ea-text-muted ea-text-xs">
                    {fileName ? <span className="ea-mono">{fileName}</span> : <span>{r.kind}</span>}
                    {r.remoteKey && <span> · Offsite copy</span>}
                    {r.message && r.status === 'FAILED' && (
                      <span style={{ color: 'var(--der-danger-ink)' }}> · {r.message}</span>
                    )}
                  </div>
                </td>
                <td>
                  <Status tone={
                    ok ? 'success'
                    : r.status === 'FAILED' ? 'danger' : 'warning'}>
                    {backupStatusLabel(r.status)}
                  </Status>
                </td>
                <td className="ea-mono ea-text-xs">{fmtBytes(r.archiveBytes)}</td>
                <td>
                  {!ok ? (
                    <span className="ea-text-muted ea-text-xs">—</span>
                  ) : ver ? (
                    <Status tone={verOk ? 'success' : 'danger'}>
                      {verOk ? 'Verified' : 'Failed check'}
                    </Status>
                  ) : (
                    <span className="ea-text-muted ea-text-xs">Not verified</span>
                  )}
                </td>
                <td className="ea-text-xs" title={fmtDate(r.requestedAt)}>
                  <div>{fmtAgo(r.requestedAt)}</div>
                  <div className="ea-text-muted ea-mono">{fmtDate(r.requestedAt)}</div>
                </td>
                <td className="ea-text-right">
                  <div style={{ display: 'inline-flex', gap: 6, alignItems: 'center' }}>
                    {canDownload && (
                      <a href={edgeApi.backupArchiveUrl(r.runId)}
                         download
                         className="ea-btn ea-btn--ghost ea-btn--sm"
                         data-test={`backup-download-${r.runId}`}>
                        Download
                      </a>
                    )}
                    {ok && verifyEnabled && (
                      <button type="button"
                              className="ea-btn ea-btn--ghost ea-btn--sm"
                              disabled={verifyingRunId !== null}
                              data-test={`backup-verify-${r.runId}`}
                              onClick={() => onVerify(r.runId)}>
                        {verifyingRunId === r.runId ? 'Checking…' : 'Verify'}
                      </button>
                    )}
                    {ok && (
                      <button type="button"
                              className="ea-btn ea-btn--ghost ea-btn--sm"
                              data-test={`backup-restore-${r.runId}`}
                              onClick={() => navigate(`/restore?runId=${r.runId}`)}>
                        Restore…
                      </button>
                    )}
                  </div>
                </td>
              </tr>
            );
          })}
        </tbody>
      </table>
      <TablePager {...paged.pagerProps} />
    </div>
  );
}

/* ─── /restore ───────────────────────────────────────────────────── */
export function RestoreList(): JSX.Element {
  const [searchParams] = useSearchParams();
  const initialRunId = searchParams.get('runId') ?? '';
  const [rows, setRows] = useState<edgeApi.RestoreRow[] | null>(null);
  const [backups, setBackups] = useState<edgeApi.BackupRow[]>([]);
  const [verifyHist, setVerifyHist] = useState<edgeApi.BackupVerifyRow[]>([]);
  const [err, setErr] = useState<string | null>(null);
  const [msg, setMsg] = useState<string | null>(null);
  const [kind, setKind] = useState<edgeApi.RestoreKind>('LOCAL');
  const [localRunId, setLocalRunId] = useState<string>(initialRunId);
  const [remoteUri, setRemoteUri] = useState('');
  const [uploadFile, setUploadFile] = useState<File | null>(null);
  const [busy, setBusy] = useState(false);

  async function reload(): Promise<void> {
    const [a, b, c] = await Promise.allSettled([
      edgeApi.listRestores(),
      edgeApi.listBackups(),
      edgeApi.backupVerifyHistory(25),
    ]);
    if (a.status === 'fulfilled') setRows(a.value);
    else { setErr(a.reason instanceof Error ? a.reason.message : String(a.reason)); return; }
    if (b.status === 'fulfilled') setBackups(b.value);
    if (c.status === 'fulfilled') setVerifyHist(c.value);
  }
  useEffect(() => { reload().catch(() => undefined); }, []);

  const hasRestoreInFlight = (rows ?? []).some(
    (r) => r.status === 'REQUESTED' || r.status === 'QUEUED' || r.status === 'RUNNING',
  );
  useEffect(() => {
    if (!hasRestoreInFlight) return;
    const id = window.setInterval(() => { reload().catch(() => undefined); }, 5_000);
    return () => window.clearInterval(id);
  }, [hasRestoreInFlight]);

  /* EA-31 §"Show backup identity, version, checksum, scope,
   * verification results": restore from a LOCAL backup needs to show
   * the selected backup's run + the latest verify row for it so the
   * operator sees what they're about to replay. */
  const successBackups = backups.filter((b) => b.status === 'SUCCESS');
  const selected = successBackups.find((b) => String(b.runId) === localRunId);
  const selectedVerify = selected
    ? verifyHist.find((v) => v.backupRunId === selected.runId) ?? null
    : null;

  function canSubmit(): boolean {
    if (busy) return false;
    if (kind === 'LOCAL') return selected != null;
    if (kind === 'REMOTE') return remoteUri.trim().length > 0;
    return uploadFile != null;
  }

  async function submit(): Promise<void> {
    if (!canSubmit()) return;
    const label = kind === 'LOCAL' ? `backup run #${selected!.runId}`
      : kind === 'REMOTE' ? remoteUri.trim()
      : uploadFile!.name;
    if (!window.confirm(
      `Restore from ${label}?\n\nThis overwrites the local database.`)) return;
    setBusy(true); setMsg(null); setErr(null);
    try {
      let source: string;
      if (kind === 'UPLOAD') {
        const up = await edgeApi.uploadRestoreArchive(uploadFile!);
        source = up.uploadKey;
      } else if (kind === 'LOCAL') {
        source = `backup-run://${selected!.runId}`;
      } else {
        source = remoteUri.trim();
      }
      await edgeApi.requestRestore(kind, source);
      setMsg('Restore request recorded.');
      setRemoteUri(''); setUploadFile(null);
      await reload();
    } catch (e: unknown) {
      setErr(e instanceof Error ? e.message : String(e));
    } finally { setBusy(false); }
  }

  if (err && !rows) return <ErrorBlock title="Restores failed" testId="err-restore">{err}</ErrorBlock>;
  if (!rows) return <LoadingBlock testId="loading" />;

  return (
    <div className="ea-screen" data-test="restore-tools">
      <BackupTabBar />
      <SyncStatusBar
        tone="muted"
        title="Restore"
        statusLabel={`${rows.length} on record`}
        subtitle={<span>Restore the local DER database from a verified backup run, uploaded archive, or remote URI.</span>}
        actions={
          <button type="button" className="ea-btn ea-btn--ghost ea-btn--sm"
                  data-test="restore-refresh"
                  onClick={() => { reload().catch(() => undefined); }}>
            <UiIcon icon="refresh" size={14} /><span>Refresh</span>
          </button>
        }
      />

      <div className="ea-callout ea-callout--warning" role="note" data-test="restore-safety-notice">
        <strong>Before restoring:</strong> Restoring replaces the local DER database. Take a fresh{' '}
        <Link to="/backup">Full backup</Link> first if you may need to recover recent local captures.
      </div>

      {msg && (
        <div className="ea-callout ea-callout--success" role="status"
             data-test="restore-msg">{msg}</div>
      )}
      {err && (
        <ErrorBlock title="Restore action failed" testId="err-restore-action">{err}</ErrorBlock>
      )}

      <Panel title="Request a restore">
        <fieldset className="ea-field" data-test="restore-kind">
          <legend className="ea-field-label">Source</legend>
          <div className="ea-radio-group">
            {(['LOCAL', 'UPLOAD', 'REMOTE'] as const).map((k) => (
              <label key={k} className="ea-radio">
                <input type="radio" name="restore-kind"
                       data-test={`restore-kind-${k.toLowerCase()}`}
                       value={k} checked={kind === k}
                       onChange={() => setKind(k)} />
                <span>
                  {k === 'LOCAL' ? 'Local backup run'
                    : k === 'UPLOAD' ? 'Upload archive'
                    : 'Remote URI'}
                </span>
              </label>
            ))}
          </div>
        </fieldset>

        {kind === 'LOCAL' && (
          <div className="ea-field">
            <label className="ea-field-label" htmlFor="restore-run-select">
              Backup run
            </label>
            <select id="restore-run-select"
                    className="ea-input"
                    data-test="restore-run-select"
                    value={localRunId}
                    onChange={(e) => setLocalRunId(e.target.value)}>
              <option value="">— choose —</option>
              {successBackups.map((b) => (
                <option key={b.runId} value={String(b.runId)}
                        data-test={`restore-run-opt-${b.runId}`}>
                  #{b.runId} · {b.kind} · {fmtDate(b.requestedAt)}
                </option>
              ))}
            </select>
            {successBackups.length === 0 && (
              <span className="ea-field-hint">No successful backups available.</span>
            )}
          </div>
        )}

        {kind === 'UPLOAD' && (
          <div className="ea-field">
            <label className="ea-field-label" htmlFor="restore-upload">
              Archive
            </label>
            <input type="file" id="restore-upload"
                   data-test="restore-upload"
                   onChange={(e) => setUploadFile(e.target.files?.[0] ?? null)} />
            {uploadFile && (
              <span className="ea-field-hint"
                    data-test="restore-upload-chosen">
                {uploadFile.name} · {Math.round(uploadFile.size / 1024)} KB
              </span>
            )}
          </div>
        )}

        {kind === 'REMOTE' && (
          <label className="ea-field">
            <span className="ea-field-label">Source URI</span>
            <input className="ea-input ea-mono"
                   data-test="restore-remote-uri"
                   value={remoteUri}
                   onChange={(e) => setRemoteUri(e.target.value)}
                   placeholder="file:///path/to/backup.tar.gz" />
          </label>
        )}

        <div className="ea-mapping-form-actions">
          <button type="button" className="ea-btn ea-btn--primary"
                  data-test="restore-submit"
                  disabled={!canSubmit()}
                  onClick={() => { submit().catch(() => undefined); }}>
            {busy ? 'Submitting…' : 'Request restore'}
          </button>
        </div>
      </Panel>

      {kind === 'LOCAL' && selected && (
        <Panel title="Selected backup"
               action={
                 <Status tone={
                   selectedVerify == null ? 'muted'
                     : selectedVerify.outcome === 'PASSED'
                       || selectedVerify.outcome === 'SUCCESS' ? 'success'
                     : 'danger'}>
                   {selectedVerify?.outcome ?? 'Never verified'}
                 </Status>
               }>
          <dl className="ea-def-list" data-test="restore-selected-backup">
            <div className="ea-def-row"><dt>Run ID</dt>
              <dd className="ea-mono">{selected.runId}</dd></div>
            <div className="ea-def-row"><dt>Kind</dt>
              <dd>{selected.kind}</dd></div>
            <div className="ea-def-row"><dt>Archive size</dt>
              <dd className="ea-mono">{fmtBytes(selected.archiveBytes)}</dd></div>
            {selected.pgDumpVersion && (
              <div className="ea-def-row"><dt>pg_dump version</dt>
                <dd className="ea-mono ea-text-xs">{selected.pgDumpVersion}</dd></div>
            )}
            <div className="ea-def-row"><dt>Requested at</dt>
              <dd className="ea-mono">{fmtDate(selected.requestedAt)}</dd></div>
            <div className="ea-def-row"><dt>Last verification</dt>
              <dd>
                {selectedVerify
                  ? (
                    <>
                      <span className="ea-mono">{fmtDate(selectedVerify.verifiedAt)}</span>
                      {selectedVerify.reason && (
                        <span className="ea-text-muted" style={{ marginLeft: 8, fontSize: 12 }}>
                          · {selectedVerify.reason}
                        </span>
                      )}
                    </>
                  )
                  : <span className="ea-text-muted">
                      Not verified — restore will proceed without a round-trip proof.
                    </span>}
              </dd></div>
          </dl>
        </Panel>
      )}

      <Panel title="History">
        {rows.length === 0 ? (
          <p className="ea-text-muted">No restores recorded.</p>
        ) : (
          <RestoreRunsTable rows={rows} />
        )}
      </Panel>
    </div>
  );
}

function RestoreRunsTable({ rows }: { rows: ReadonlyArray<edgeApi.RestoreRow> }): JSX.Element {
  const paged = usePaged(rows, 25);
  return (
    <div className="ea-table-wrap">
      <table className="ea-table ea-table--dense ea-table--nowrap">
        <thead><tr>
          <th scope="col" className="ea-col-w-90">Run ID</th>
          <th scope="col">Source</th>
          <th scope="col" className="ea-col-w-110">Status</th>
          <th scope="col" className="ea-col-w-140 ea-text-right">Requested</th>
        </tr></thead>
        <tbody>
          {paged.rows.map((r) => (
            <tr key={r.runId}>
              <td className="ea-mono">{r.runId}</td>
              <td className="ea-mono ea-text-xs" title={r.source}>{r.source}</td>
              <td>
                <Status tone={
                  r.status === 'SUCCESS' ? 'success'
                  : r.status === 'FAILED' ? 'danger' : 'warning'}>
                  {r.status}
                </Status>
              </td>
              <td className="ea-mono ea-text-xs ea-text-right">{fmtDate(r.requestedAt)}</td>
            </tr>
          ))}
        </tbody>
      </table>
      <TablePager {...paged.pagerProps} />
    </div>
  );
}

