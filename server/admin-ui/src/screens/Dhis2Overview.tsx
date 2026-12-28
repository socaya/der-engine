import { useEffect, useState } from 'react';
import * as edgeApi from '../api/edgeApi';
import { fmtAgo, fmtDate, SyncStatusBar } from './shared';
import { ErrorBlock, LoadingBlock } from '../components/ScreenStates';
import { UiIcon } from '../components/UiIcon';

/**
 * `/dhis2` — Central DHIS2 Connection.
 *
 * Uses progressive disclosure:
 *   1. Primary card — only the essential Central DHIS2 URL & credentials.
 *   2. Collapsible "Advanced compatibility & API proxy" disclosure — tucked away
 *      for expert administrators so facility admins aren't overwhelmed by
 *      low-level timeout, version-pin, and proxy-bypass switches.
 */
export function Dhis2Overview(): JSX.Element {
  const [si, setSi] = useState<edgeApi.SystemInfo | null>(null);
  const [c, setC] = useState<edgeApi.CompatSnapshot | null>(null);
  const [cfg, setCfg] = useState<edgeApi.Dhis2ConnectionPayload | null>(null);
  const [draft, setDraft] = useState<Partial<edgeApi.Dhis2ConnectionPayload>>({});
  const [refreshing, setRefreshing] = useState(false);
  const [saving, setSaving] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  const [msg, setMsg] = useState<string | null>(null);

  async function reload(): Promise<void> {
    const r = await Promise.allSettled([
      edgeApi.systemInfo(), edgeApi.compat(),
      edgeApi.readDhis2Connection(),
    ]);
    if (r[0].status === 'fulfilled') setSi(r[0].value);
    if (r[1].status === 'fulfilled') setC(r[1].value);
    if (r[2].status === 'fulfilled') { setCfg(r[2].value); setDraft(r[2].value); }
  }
  useEffect(() => { reload().catch(() => undefined); }, []);

  async function probeNow(): Promise<void> {
    setRefreshing(true); setErr(null); setMsg(null);
    try {
      setC(await edgeApi.refreshCompat());
      setSi(await edgeApi.systemInfo());
    } catch (e) { setErr(e instanceof Error ? e.message : String(e)); }
    finally { setRefreshing(false); }
  }

  async function save(): Promise<void> {
    setSaving(true); setErr(null); setMsg(null);
    try {
      const payload: Partial<edgeApi.Dhis2ConnectionPayload> = { ...draft };
      if (payload.password === '***') delete (payload as Record<string, unknown>).password;
      if (payload.patToken === '***') delete (payload as Record<string, unknown>).patToken;
      const saved = await edgeApi.writeDhis2Connection(payload);
      setCfg(saved); setDraft(saved);
      setMsg('Connection settings saved. Changes take effect on the next sync or connection test.');
    } catch (e) { setErr(e instanceof Error ? e.message : String(e)); }
    finally { setSaving(false); }
  }
  function set<K extends keyof edgeApi.Dhis2ConnectionPayload>(
      k: K, v: edgeApi.Dhis2ConnectionPayload[K] | string | boolean | number | null): void {
    setDraft((d) => ({ ...d, [k]: v as edgeApi.Dhis2ConnectionPayload[K] }));
  }

  if (!si || !c || !cfg) return <LoadingBlock testId="loading" />;

  const reach = c.probeReachable;
  const authKind: 'PAT' | 'Basic' | 'none' = cfg.patTokenSet ? 'PAT' : cfg.passwordSet ? 'Basic' : 'none';

  return (
    <div className="ea-screen" data-test="cap-dhis2-hub">
      <SyncStatusBar
        tone={reach ? 'success' : 'danger'}
        title="Central DHIS2"
        statusLabel={reach ? 'Central reachable' : 'Central unreachable'}
        subtitle={
          <>
            <span>Version <strong>{c.centralVersion ?? '—'}</strong></span>
            <span>·</span>
            <span>Response time <strong>{si.dhis2.probeDurationMs != null ? `${si.dhis2.probeDurationMs} ms` : '—'}</strong></span>
            <span>·</span>
            <span>Auth <strong>{authKind === 'PAT' ? 'PAT (Bearer)' : authKind === 'Basic' ? 'Basic' : 'none'}</strong></span>
            <span>·</span>
            <span>Last check <strong>{c.capturedAt ? fmtAgo(c.capturedAt) : '—'}</strong></span>
          </>
        }
        actions={
          <>
            <button type="button" className="ea-btn ea-btn--ghost ea-btn--sm"
                    disabled={refreshing}
                    data-test="dhis2-probe-now"
                    onClick={() => { probeNow().catch(() => undefined); }}>
              <UiIcon icon="refresh" size={14} />
              <span>{refreshing ? 'Testing…' : 'Test connection'}</span>
            </button>
            <button type="button" className="ea-btn ea-btn--primary ea-btn--sm"
                    disabled={saving}
                    data-test="dhis2-save"
                    onClick={() => { save().catch(() => undefined); }}>
              <span>{saving ? 'Saving…' : 'Save connection'}</span>
            </button>
          </>
        }
      />

      {msg && <p className="ea-saved" data-test="dhis2-saved">{msg}</p>}
      {err && <ErrorBlock title="Connection error" testId="err-dhis2-hub">{err}</ErrorBlock>}

      <section className="ea-card ea-form-card" data-test="dhis2-connection-form">
        <div className="ea-form-section">
          <div className="ea-form-section-head">
            <h2>Central DHIS2 server</h2>
            <p>Enter the server address and either a Personal Access Token (recommended) or service-account login.</p>
          </div>
          <div className="ea-form-grid">
            <label className="ea-field ea-grid-full">
              <span className="ea-field-label">Server URL</span>
              <input className="ea-input ea-mono" type="url"
                     placeholder="https://dhis.example.org/dhis"
                     value={draft.baseUrl ?? ''}
                     onChange={(e) => set('baseUrl', e.target.value)} />
              <span className="ea-field-hint">
                No trailing slash. Default server URL: {si.dhis2.centralBaseUrl ?? '—'}
              </span>
            </label>
            <label className="ea-field">
              <span className="ea-field-label">Personal access token (PAT)</span>
              <input className="ea-input ea-mono" type="password" autoComplete="new-password"
                     placeholder={cfg.patTokenSet ? 'leave blank to keep ***' : 'd2pat_xxx…'}
                     value={draft.patToken === '***' ? '' : (draft.patToken ?? '')}
                     onChange={(e) => set('patToken', e.target.value)} />
              <span className="ea-field-hint">
                {cfg.patTokenSet
                  ? 'A PAT (Bearer) token is saved. Leave blank to keep it unchanged.'
                  : 'Recommended. Generate a token in Central DHIS2 under User Settings.'}
              </span>
            </label>
            <label className="ea-field">
              <span className="ea-field-label">Service account username</span>
              <input className="ea-input" type="text" autoComplete="off"
                     value={draft.username ?? ''}
                     onChange={(e) => set('username', e.target.value)} />
              <span className="ea-field-hint">
                Used only when authenticating with Basic username &amp; password.
              </span>
            </label>
            <label className="ea-field">
              <span className="ea-field-label">Service account password</span>
              <input className="ea-input" type="password" autoComplete="new-password"
                     placeholder={cfg.passwordSet ? 'leave blank to keep ***' : 'password'}
                     value={draft.password === '***' ? '' : (draft.password ?? '')}
                     onChange={(e) => set('password', e.target.value)} />
              <span className="ea-field-hint">
                {cfg.passwordSet
                  ? 'A password is already saved. Leave blank to keep it unchanged.'
                  : 'Stored encrypted at rest on this DER server.'}
              </span>
            </label>
          </div>
        </div>

        {/* Progressive disclosure: keep expert compatibility & API proxy settings collapsed by default */}
        <details className="ea-disclosure" data-test="dhis2-advanced-disclosure">
          <summary className="ea-disclosure__summary">
            <span>Advanced compatibility &amp; API proxy</span>
            <span className="ea-disclosure__sub">
              Timeouts, version limits, and direct /api/** proxy controls
            </span>
          </summary>
          <div className="ea-disclosure__body">
            <div className="ea-form-section">
              <div className="ea-form-section-head">
                <h2>Compatibility &amp; timeouts</h2>
                <p>Control how DER validates the Central DHIS2 version before syncing.</p>
              </div>
              <div className="ea-form-grid">
                <label className="ea-field">
                  <span className="ea-field-label">Connection timeout (ms)</span>
                  <input className="ea-input ea-mono" type="number" min={1000} max={120000}
                         value={draft.connectTimeoutMillis ?? ''}
                         onChange={(e) => set('connectTimeoutMillis', e.target.value ? Number(e.target.value) : null)} />
                </label>
                <label className="ea-field">
                  <span className="ea-field-label">Version check mode</span>
                  <select className="ea-input" value={draft.compatMode ?? 'strict'}
                          onChange={(e) => set('compatMode', e.target.value)}>
                    <option value="strict">Strict — pause sync if Central version cannot be verified</option>
                    <option value="permissive">Permissive — warn only and continue running</option>
                  </select>
                </label>
                <label className="ea-field">
                  <span className="ea-field-label">Minimum supported DHIS2 version</span>
                  <input className="ea-input ea-mono" placeholder="2.41"
                         value={draft.minSupportedVersion ?? ''}
                         onChange={(e) => set('minSupportedVersion', e.target.value)} />
                </label>
                <label className="ea-field">
                  <span className="ea-field-label">Maximum tested version</span>
                  <input className="ea-input ea-mono" placeholder="2.44"
                         value={draft.maxTestedVersion ?? ''}
                         onChange={(e) => set('maxTestedVersion', e.target.value)} />
                </label>
                <label className="ea-field">
                  <span className="ea-field-label">Compatibility cache lifetime (hours)</span>
                  <input className="ea-input ea-mono" type="number" min={1} max={720}
                         value={draft.snapshotTtlHours ?? ''}
                         onChange={(e) => set('snapshotTtlHours', e.target.value ? Number(e.target.value) : null)} />
                </label>
                <label className="ea-field">
                  <span className="ea-field-label">Allow version mismatch</span>
                  <label className="ea-flag-row">
                    <input type="checkbox" className="ea-switch"
                           checked={!!draft.allowMismatch}
                           onChange={(e) => set('allowMismatch', e.target.checked)} />
                    <span className="ea-flag-name">
                      Continue starting even if Central DHIS2 is outside the tested version range
                    </span>
                  </label>
                </label>
              </div>
            </div>

            <div className="ea-form-section">
              <div className="ea-form-section-head">
                <h2>Direct DHIS2 API proxy</h2>
                <p>Optionally forward uncached read requests directly to Central DHIS2 when online.</p>
              </div>
              <div className="ea-form-grid">
                <label className="ea-field">
                  <span className="ea-field-label">Enable read proxy</span>
                  <label className="ea-flag-row">
                    <input type="checkbox" className="ea-switch"
                           checked={!!draft.proxyEnabled}
                           onChange={(e) => set('proxyEnabled', e.target.checked)} />
                    <span className="ea-flag-name">Forward read-only /api/** requests when Central is reachable</span>
                  </label>
                </label>
                <label className="ea-field">
                  <span className="ea-field-label">Allow direct writes (not recommended)</span>
                  <label className="ea-flag-row">
                    <input type="checkbox" className="ea-switch"
                           checked={!!draft.proxyAllowWrites}
                           onChange={(e) => set('proxyAllowWrites', e.target.checked)} />
                    <span className="ea-flag-name">
                      Forward write requests directly — bypasses DER&apos;s offline sync queue
                    </span>
                  </label>
                </label>
                <label className="ea-field ea-grid-full">
                  <span className="ea-field-label">Allowed path prefixes (comma-separated, blank = defaults)</span>
                  <input className="ea-input ea-mono"
                         placeholder="/api/analytics,/api/dataStore,…"
                         value={draft.proxyAllowPaths ?? ''}
                         onChange={(e) => set('proxyAllowPaths', e.target.value)} />
                </label>
              </div>
            </div>
          </div>
        </details>
      </section>

      <section>
        <div className="ea-section-title">Last connection check</div>
        <dl className="ea-def-list">
          <div className="ea-def-row"><dt>Default server URL</dt>
            <dd className="ea-mono">{si.dhis2.centralBaseUrl ?? '—'}</dd></div>
          <div className="ea-def-row"><dt>Observed Central DHIS2 version</dt>
            <dd>{si.dhis2.centralVersion ?? '—'}</dd></div>
          <div className="ea-def-row"><dt>Last checked</dt>
            <dd className="ea-mono">{si.dhis2.capturedAt ? fmtDate(si.dhis2.capturedAt) : '—'}</dd></div>
          <div className="ea-def-row"><dt>Result</dt>
            <dd>{si.dhis2.reason ?? '—'}</dd></div>
        </dl>
      </section>
    </div>
  );
}
