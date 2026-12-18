import { useEffect, useRef, useState, type ChangeEvent, type FormEvent } from 'react';
import * as edgeApi from '../api/edgeApi';
import * as manifestParser from './parseAppManifest';
import type { ParsedKind, ParsedManifest } from './parseAppManifest';
import { Panel, RowMenu } from './shared';

/**
 * EA App catalogue — admin installs, upgrades, enables/disables and
 * deletes the deep-link app bundles served to each device client.
 *
 * Reads at `GET /edge-api/v1/apps`. Mutating calls hit
 * `POST /edge-api/v1/admin/apps/...` and `DELETE /.../:appId`. The
 * server signs bundles on write — the admin-ui just posts raw bytes.
 */
export function AppCatalogue(): JSX.Element {
  const [apps, setApps] = useState<edgeApi.AppCatalogueEntry[]>([]);
  const [dhis2Apps, setDhis2Apps] = useState<edgeApi.InstalledDhis2App[]>([]);
  const [loaded, setLoaded] = useState(false);
  const [msg, setMsg] = useState<{ kind: 'ok' | 'err'; text: string } | null>(null);

  // Optimistic enable/disable overlay. Cleared on reload (server state wins).
  const [disabledIds, setDisabledIds] = useState<ReadonlySet<string>>(new Set());

  // App Hub browser state. Opened on-demand to avoid calling App Hub
  // on every catalogue page load — some pilot sites are air-gapped.
  const [hubOpen, setHubOpen] = useState(false);
  const [hubApps, setHubApps] = useState<edgeApi.AppHubListing[]>([]);
  const [hubLoading, setHubLoading] = useState(false);
  const [hubError, setHubError] = useState<string | null>(null);
  const [hubInstallingKey, setHubInstallingKey] = useState<string | null>(null);

  // Merged-table filters. The catalogue combines two underlying
  // sources (signed bundles + DHIS2 custom apps). Operators often
  // know "I want the DHIS2 Capture app" but not which source it
  // lives in — the filter lets them narrow by type, and the search
  // input matches against appKey + displayName.
  type TypeFilter = 'all' | 'der' | 'dhis2';
  const [typeFilter, setTypeFilter] = useState<TypeFilter>('all');
  const [searchQuery, setSearchQuery] = useState('');

  // Install form state
  const [installOpen, setInstallOpen] = useState(false);
  const [installAppKey, setInstallAppKey] = useState('');
  const [installDisplayName, setInstallDisplayName] = useState('');
  const [installModule, setInstallModule] = useState('');
  const [installVersion, setInstallVersion] = useState('');
  const [installRequires, setInstallRequires] = useState('');
  const [installBusy, setInstallBusy] = useState(false);
  const installFileRef = useRef<HTMLInputElement>(null);
  // Classification of the currently-selected install file. Drives
  // which endpoint the submit posts to and which form fields to
  // show. `unknown` = no file yet (or an unrecognised layout) — the
  // form falls back to the signed-bundle contract so the admin can
  // hand-fill if they insist.
  const [installKind, setInstallKind] = useState<ParsedKind>('unknown');
  const [installPreview, setInstallPreview] = useState<ParsedManifest>({});

  // Upgrade dialog — scoped to one row at a time
  const [upgradeFor, setUpgradeFor] = useState<string | null>(null);
  const [upgradeVersion, setUpgradeVersion] = useState('');
  const [upgradeRequires, setUpgradeRequires] = useState('');
  const [upgradeBusy, setUpgradeBusy] = useState(false);
  const upgradeFileRef = useRef<HTMLInputElement>(null);

  async function reload(): Promise<void> {
    try {
      // Fetch both lists in parallel so a slow one doesn't delay
      // the other. Signed-bundle failures are fatal (something's
      // very wrong); DHIS2-list failures just log and show empty
      // because they're the newer surface.
      const [sig, dhis2] = await Promise.allSettled([
        edgeApi.listApps(),
        edgeApi.listDhis2Apps(),
      ]);
      if (sig.status === 'fulfilled') {
        setApps(sig.value.apps);
      } else {
        setMsg({ kind: 'err', text: (sig.reason as Error).message });
      }
      if (dhis2.status === 'fulfilled') {
        setDhis2Apps(dhis2.value);
      } else {
        setDhis2Apps([]);
      }
      setDisabledIds(new Set());
      setLoaded(true);
    } catch (err) {
      setMsg({ kind: 'err', text: (err as Error).message });
    }
  }
  useEffect(() => { void reload(); }, []);

  async function reloadHub(): Promise<void> {
    setHubLoading(true);
    setHubError(null);
    try {
      const r = await edgeApi.listAppHubApps();
      setHubApps(r);
    } catch (err) {
      setHubError((err as Error).message);
      setHubApps([]);
    } finally {
      setHubLoading(false);
    }
  }

  async function onInstallFromHub(row: edgeApi.AppHubListing): Promise<void> {
    setHubInstallingKey(row.appKey);
    setMsg(null);
    try {
      await edgeApi.installDhis2AppFromHub(row.downloadUrl);
      setMsg({ kind: 'ok',
               text: `Installed ${row.displayName} ${row.version} from App Hub.` });
      await reload();
      await reloadHub();
    } catch (err) {
      setMsg({ kind: 'err',
               text: `App Hub install failed: ${(err as Error).message}` });
    } finally {
      setHubInstallingKey(null);
    }
  }

  async function onDeleteDhis2(app: edgeApi.InstalledDhis2App): Promise<void> {
    if (!window.confirm(`Uninstall DHIS2 app "${app.displayName}"?`)) {
      return;
    }
    setMsg(null);
    try {
      await edgeApi.uninstallDhis2App(app.appId);
      setMsg({ kind: 'ok', text: `Uninstalled ${app.displayName}.` });
      await reload();
    } catch (err) {
      setMsg({ kind: 'err', text: (err as Error).message });
    }
  }

  function resetInstallForm(): void {
    setInstallAppKey('');
    setInstallDisplayName('');
    setInstallModule('');
    setInstallVersion('');
    setInstallRequires('');
    setInstallKind('unknown');
    setInstallPreview({});
    if (installFileRef.current) installFileRef.current.value = '';
  }

  /** On file-select, inspect the archive to decide which install
   *  flow this bundle maps to, then auto-fill the signed-bundle
   *  form fields when relevant. Never overwrites an admin-typed
   *  value — operator intent wins. */
  async function onInstallFileChange(e: ChangeEvent<HTMLInputElement>): Promise<void> {
    const file = e.target.files?.[0];
    if (!file) {
      setInstallKind('unknown');
      setInstallPreview({});
      return;
    }
    const parsed = await manifestParser.parseAppManifest(file);
    setInstallKind(parsed.kind);
    setInstallPreview(parsed.fields);
    // DHIS2 flow: fields are informational only (the server reads
    // manifest.webapp itself); skip auto-fill of the signed-bundle
    // inputs since they won't be submitted.
    if (parsed.kind !== 'signed') return;
    const mf = parsed.fields;
    if (mf.appKey && installAppKey === '') setInstallAppKey(mf.appKey);
    if (mf.displayName && installDisplayName === '') setInstallDisplayName(mf.displayName);
    if (mf.module && installModule === '') setInstallModule(mf.module);
    if (mf.version && installVersion === '') setInstallVersion(mf.version);
    if (mf.requiresDerApi && installRequires === '') setInstallRequires(mf.requiresDerApi);
  }

  function resetUpgradeForm(): void {
    setUpgradeFor(null);
    setUpgradeVersion('');
    setUpgradeRequires('');
    if (upgradeFileRef.current) upgradeFileRef.current.value = '';
  }

  async function onInstall(e: FormEvent<HTMLFormElement>): Promise<void> {
    e.preventDefault();
    const file = installFileRef.current?.files?.[0];
    if (!file) {
      setMsg({ kind: 'err', text: 'Choose a bundle file to install.' });
      return;
    }
    setInstallBusy(true);
    setMsg(null);
    try {
      if (installKind === 'dhis2') {
        // ADR-0005 path — server parses manifest.webapp itself;
        // we post the raw file and let it serve at
        // `/dhis-web-<appKey>/**`.
        await edgeApi.installDhis2App(file);
        const name = installPreview.displayName
                  || installPreview.appKey
                  || file.name;
        setMsg({ kind: 'ok',
                 text: `Installed DHIS2 app "${name}". Served at /dhis-web-${
                         installPreview.appKey ?? '<key>'}/.` });
      } else {
        // ADR-0037 signed-bundle path.
        await edgeApi.installApp({
          file,
          appKey: installAppKey.trim(),
          displayName: installDisplayName.trim(),
          module: installModule.trim() === '' ? null : installModule.trim(),
          version: installVersion.trim(),
          requiresDerApi: installRequires.trim(),
        });
        setMsg({ kind: 'ok',
                 text: `Installed ${installDisplayName || installAppKey}.` });
      }
      resetInstallForm();
      setInstallOpen(false);
      await reload();
    } catch (err) {
      setMsg({ kind: 'err', text: (err as Error).message });
    } finally {
      setInstallBusy(false);
    }
  }

  async function onUpgrade(e: FormEvent<HTMLFormElement>): Promise<void> {
    e.preventDefault();
    const file = upgradeFileRef.current?.files?.[0];
    const appId = upgradeFor;
    if (!appId || !file) {
      setMsg({ kind: 'err', text: 'Choose a bundle file to upgrade.' });
      return;
    }
    setUpgradeBusy(true);
    setMsg(null);
    try {
      await edgeApi.upgradeApp(appId, {
        file,
        version: upgradeVersion.trim(),
        requiresDerApi: upgradeRequires.trim(),
      });
      setMsg({ kind: 'ok', text: `Upgraded ${appId} to ${upgradeVersion}.` });
      resetUpgradeForm();
      await reload();
    } catch (err) {
      setMsg({ kind: 'err', text: (err as Error).message });
    } finally {
      setUpgradeBusy(false);
    }
  }

  async function onToggle(entry: edgeApi.AppCatalogueEntry): Promise<void> {
    const currentlyDisabled = disabledIds.has(entry.appId);
    // Optimistic flip
    const nextSet = new Set(disabledIds);
    if (currentlyDisabled) nextSet.delete(entry.appId);
    else nextSet.add(entry.appId);
    setDisabledIds(nextSet);
    setMsg(null);
    try {
      if (currentlyDisabled) await edgeApi.enableApp(entry.appId);
      else await edgeApi.disableApp(entry.appId);
      setMsg({ kind: 'ok',
        text: currentlyDisabled
          ? `Enabled ${entry.displayName}.`
          : `Disabled ${entry.displayName}.` });
      await reload();
    } catch (err) {
      // Roll the optimistic flip back
      setDisabledIds(disabledIds);
      setMsg({ kind: 'err', text: (err as Error).message });
    }
  }

  async function onDelete(entry: edgeApi.AppCatalogueEntry): Promise<void> {
    const ok = typeof window !== 'undefined' && window.confirm(
      `Delete ${entry.displayName}? Device clients will lose this app on next catalogue refresh.`);
    if (!ok) return;
    setMsg(null);
    try {
      await edgeApi.deleteApp(entry.appId);
      setMsg({ kind: 'ok', text: `Deleted ${entry.displayName}.` });
      await reload();
    } catch (err) {
      setMsg({ kind: 'err', text: (err as Error).message });
    }
  }

  function onPickUpgrade(entry: edgeApi.AppCatalogueEntry): void {
    setUpgradeFor(entry.appId);
    setUpgradeVersion('');
    setUpgradeRequires(entry.requiresDerApi);
    if (upgradeFileRef.current) upgradeFileRef.current.value = '';
  }

  // Build the unified row list once per render from the two
  // underlying sources. The filter + search narrow this downstream.
  type UnifiedRow =
    | { kind: 'der'; app: edgeApi.AppCatalogueEntry }
    | { kind: 'dhis2'; app: edgeApi.InstalledDhis2App };
  const unifiedRows: UnifiedRow[] = [
    ...apps.map((a): UnifiedRow => ({ kind: 'der', app: a })),
    ...dhis2Apps.map((a): UnifiedRow => ({ kind: 'dhis2', app: a })),
  ];
  const q = searchQuery.trim().toLowerCase();
  const filteredRows = unifiedRows.filter((row) => {
    if (typeFilter === 'der' && row.kind !== 'der') return false;
    if (typeFilter === 'dhis2' && row.kind !== 'dhis2') return false;
    if (!q) return true;
    const key = row.kind === 'der' ? row.app.appKey : row.app.appKey;
    const name = row.kind === 'der' ? row.app.displayName : row.app.displayName;
    return key.toLowerCase().includes(q) || name.toLowerCase().includes(q);
  });

  return (
    <div className="ea-screen" data-test="ea-app-catalogue">
      <nav className="ea-section-tabs" role="tablist" aria-label="Apps views"
           style={{ marginBottom: 12 }}>
        <button
          type="button"
          role="tab"
          aria-selected={!hubOpen}
          className={'ea-section-tab' + (!hubOpen ? ' ea-section-tab--active' : '')}
          data-test="apps-tab-installed"
          onClick={() => setHubOpen(false)}
        >
          <span>Installed apps ({unifiedRows.length})</span>
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={hubOpen}
          className={'ea-section-tab' + (hubOpen ? ' ea-section-tab--active' : '')}
          data-test="apphub-toggle-btn"
          onClick={() => {
            const next = !hubOpen;
            setHubOpen(next);
            if (next && hubApps.length === 0) void reloadHub();
          }}
        >
          <span>DHIS2 App Hub</span>
        </button>
      </nav>

      {!hubOpen ? (
      <Panel
        title="Installed apps"
        action={
          <div style={{ display: 'flex', gap: 8, alignItems: 'center',
                        flexWrap: 'wrap' }}
               data-test="catalogue-toolbar">
            <input
              type="search"
              className="ea-input"
              placeholder="Search apps..."
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
              data-test="catalogue-search"
              style={{ width: 180 }}
            />
            <select
              className="ea-input"
              value={typeFilter}
              onChange={(e) => setTypeFilter(e.target.value as TypeFilter)}
              data-test="catalogue-type-filter"
              style={{ width: 150 }}
            >
              <option value="all">All types</option>
              <option value="der">DER (signed)</option>
              <option value="dhis2">DHIS2</option>
            </select>
            <button
              type="button"
              className="ea-btn ea-btn--primary"
              onClick={() => { setInstallOpen((v) => !v); setMsg(null); }}
              data-test="install-open-btn"
            >
              {installOpen ? 'Close' : 'Install app'}
            </button>
          </div>
        }
      >
        <p className="ea-text-muted" style={{ marginTop: 0 }}>
          DHIS2 custom apps and DER signed bundles. Search + filter above;
          install from a local <code>.zip</code> or browse the public App Hub.
        </p>
        {msg && (
          <div
            className={msg.kind === 'err' ? 'ea-notice ea-notice--error' : 'ea-notice ea-notice--ok'}
            role="status"
            data-test="app-catalogue-msg"
            style={{ padding: '8px 12px', marginBottom: 12,
                     border: '1px solid',
                     borderColor: msg.kind === 'err' ? '#a93232' : '#1a8754',
                     background: msg.kind === 'err' ? '#fdecec' : '#ecf7ef',
                     color: msg.kind === 'err' ? '#6b1f1f' : '#0f4e2d' }}
          >
            {msg.text}
          </div>
        )}

        {installOpen && (
          <form
            onSubmit={onInstall}
            data-test="install-form"
            style={{ border: '1px solid #d7dde5', borderRadius: 6,
                     padding: 12, marginBottom: 16 }}
          >
            <div>
              <label className="ea-label" htmlFor="install-file">Bundle file</label>
              <input
                id="install-file"
                ref={installFileRef}
                type="file"
                accept=".zip,application/zip,.js,.mjs,application/javascript,text/javascript"
                data-test="install-file"
                onChange={(e) => void onInstallFileChange(e)}
                style={{ width: '100%' }}
              />
              <p className="ea-text-muted" style={{ margin: '4px 0 0', fontSize: 12 }}>
                Accepts DHIS2 custom apps (<code>.zip</code> with
                <code> manifest.webapp</code> at root, ADR-0005) and
                DER-native signed bundles (<code>.js</code>/<code>.mjs</code>
                or <code>.zip</code> with <code>bundle.js</code>, ADR-0037).
                The flow is picked from the archive contents.
              </p>
            </div>

            {installKind === 'dhis2' && (
              <div
                className="ea-notice ea-notice--ok"
                role="status"
                data-test="install-kind-dhis2"
                style={{ padding: '10px 12px', marginTop: 12,
                         border: '1px solid #1a8754',
                         background: '#ecf7ef', color: '#0f4e2d' }}
              >
                <div style={{ fontWeight: 600, marginBottom: 4 }}>
                  ✓ DHIS2 custom app detected
                </div>
                <div style={{ fontSize: 13 }}>
                  <code>manifest.webapp</code> at root. Posts to{' '}
                  <code>/edge-api/v1/apps/install</code>; will serve at{' '}
                  <code>
                    /dhis-web-{installPreview.appKey ?? '&lt;key&gt;'}/
                  </code>.
                </div>
                {(installPreview.appKey || installPreview.displayName
                    || installPreview.version) && (
                  <ul style={{ margin: '6px 0 0 18px', fontSize: 13 }}>
                    {installPreview.appKey && (
                      <li data-test="install-preview-appkey">
                        name: <code>{installPreview.appKey}</code>
                      </li>
                    )}
                    {installPreview.displayName && (
                      <li data-test="install-preview-displayname">
                        displayName: {installPreview.displayName}
                      </li>
                    )}
                    {installPreview.version && (
                      <li data-test="install-preview-version">
                        version: <code>{installPreview.version}</code>
                      </li>
                    )}
                  </ul>
                )}
              </div>
            )}

            {installKind !== 'dhis2' && (
              <div style={{ display: 'grid',
                            gridTemplateColumns: '1fr 1fr', gap: 12,
                            marginTop: 12 }}
                   data-test="install-signed-fields">
                <div>
                  <label className="ea-label" htmlFor="install-app-key">App key</label>
                  <input
                    id="install-app-key"
                    className="ea-input"
                    value={installAppKey}
                    onChange={(e) => setInstallAppKey(e.target.value)}
                    required
                    data-test="install-app-key"
                    style={{ width: '100%' }}
                  />
                </div>
                <div>
                  <label className="ea-label" htmlFor="install-display-name">Display name</label>
                  <input
                    id="install-display-name"
                    className="ea-input"
                    value={installDisplayName}
                    onChange={(e) => setInstallDisplayName(e.target.value)}
                    required
                    data-test="install-display-name"
                    style={{ width: '100%' }}
                  />
                </div>
                <div>
                  <label className="ea-label" htmlFor="install-module">Module (optional)</label>
                  <input
                    id="install-module"
                    className="ea-input"
                    value={installModule}
                    onChange={(e) => setInstallModule(e.target.value)}
                    data-test="install-module"
                    style={{ width: '100%' }}
                  />
                </div>
                <div>
                  <label className="ea-label" htmlFor="install-version">Version</label>
                  <input
                    id="install-version"
                    className="ea-input"
                    value={installVersion}
                    onChange={(e) => setInstallVersion(e.target.value)}
                    required
                    data-test="install-version"
                    style={{ width: '100%' }}
                  />
                </div>
                <div>
                  <label className="ea-label" htmlFor="install-requires">Requires DER API</label>
                  <input
                    id="install-requires"
                    className="ea-input"
                    value={installRequires}
                    onChange={(e) => setInstallRequires(e.target.value)}
                    required
                    data-test="install-requires"
                    style={{ width: '100%' }}
                  />
                </div>
              </div>
            )}
            <div style={{ marginTop: 12 }}>
              <button
                type="submit"
                className="ea-btn ea-btn--primary"
                disabled={installBusy}
                data-test="install-submit-btn"
              >
                {installBusy ? 'Installing...' : 'Install'}
              </button>
              <button
                type="button"
                className="ea-btn"
                onClick={() => { resetInstallForm(); setInstallOpen(false); }}
                style={{ marginLeft: 8 }}
                data-test="install-cancel-btn"
              >
                Cancel
              </button>
            </div>
          </form>
        )}

        {loaded && unifiedRows.length === 0 ? (
          <p className="ea-text-muted" data-test="empty-state">
            No apps installed yet. Use Install app to add one,
            or Browse App Hub to pick from the public catalogue.
          </p>
        ) : (
          <>
            <div className="ea-text-muted" style={{ fontSize: 12, marginBottom: 6 }}
                 data-test="catalogue-row-count">
              Showing {filteredRows.length} of {unifiedRows.length} apps
              {typeFilter !== 'all' && ` · type=${typeFilter}`}
              {q && ` · search="${searchQuery.trim()}"`}
            </div>
            <table
              className="ea-table ea-table--dense ea-table--nowrap"
              data-test="apps-table"
              style={{ width: '100%' }}
            >
              {/* Phase-4B single-line table: stacked sub-lines
                  (name + appKey + module in one cell; requires + SHA
                  in another) flattened into dedicated columns so
                  every row renders on one line with ellipsis
                  overflow. Supporting detail (module path, full
                  bundle SHA) moves to cell `title` tooltips. */}
              <thead>
                <tr>
                  <th scope="col">App name</th>
                  <th scope="col" className="ea-col-w-140">App key</th>
                  <th scope="col" className="ea-col-w-140">Module</th>
                  <th scope="col" className="ea-col-w-110">Type</th>
                  <th scope="col" className="ea-col-w-90">Version</th>
                  <th scope="col" className="ea-col-w-110">Requires</th>
                  <th scope="col" className="ea-col-w-110">Bundle</th>
                  <th scope="col" className="ea-col-w-48 ea-text-right">Actions</th>
                </tr>
              </thead>
              <tbody>
                {filteredRows.map((row) => {
                  if (row.kind === 'der') {
                    const a = row.app;
                    const disabled = disabledIds.has(a.appId);
                    return (
                      <tr key={`der-${a.appId}`} data-test={`app-row-${a.appId}`}>
                        <td className="ea-fw-medium">
                          {a.displayName}
                        </td>
                        <td className="ea-mono ea-text-xs ea-text-muted">
                          {a.appKey}
                        </td>
                        <td className="ea-mono ea-text-xs ea-text-muted"
                            title={a.module ?? ''}>
                          {a.module ?? '—'}
                        </td>
                        <td data-test={`type-${a.appId}`}>
                          <span className="ea-chip ea-chip--primary">
                            DER (signed)
                          </span>
                        </td>
                        <td className="ea-mono ea-text-xs">{a.version}</td>
                        <td className="ea-mono ea-text-xs"
                            title={`DER API ${a.requiresDerApi}`}>
                          API {a.requiresDerApi}
                        </td>
                        <td>
                          <code title={a.bundleSha256}
                                data-test={`sha-${a.appId}`}
                                className="ea-mono ea-text-xs">
                            {a.bundleSha256.slice(0, 10)}
                          </code>
                        </td>
                        <td className="ea-text-right"
                            data-test={`row-actions-${a.appId}`}>
                          <RowMenu
                            items={[
                              { label: 'Upgrade',
                                onSelect: () => onPickUpgrade(a) },
                              { label: disabled ? 'Enable' : 'Disable',
                                onSelect: () => { void onToggle(a); } },
                              { label: 'Delete',
                                onSelect: () => { void onDelete(a); },
                                danger: true },
                            ]}
                          />
                        </td>
                      </tr>
                    );
                  }
                  // row.kind === 'dhis2'
                  const a = row.app;
                  const deepLink = `/dhis-web-${a.appKey}/`;
                  return (
                    <tr key={`dhis2-${a.appId}`}
                        data-test={`dhis2-app-row-${a.appKey}`}>
                      <td className="ea-fw-medium" title={deepLink}>
                        {a.displayName}
                      </td>
                      <td className="ea-mono ea-text-xs ea-text-muted">
                        {a.appKey}
                      </td>
                      <td className="ea-text-muted ea-text-xs">—</td>
                      <td data-test={`dhis2-type-${a.appKey}`}>
                        <span className="ea-chip ea-chip--success">
                          DHIS2
                        </span>
                      </td>
                      <td className="ea-mono ea-text-xs">{a.version}</td>
                      <td className="ea-text-muted ea-text-xs">—</td>
                      <td>
                        <a href={deepLink}
                           target="_blank" rel="noopener noreferrer"
                           className="ea-sync-path-link ea-text-xs"
                           data-test={`dhis2-open-${a.appKey}`}>
                          Open ↗
                        </a>
                      </td>
                      <td className="ea-text-right"
                          data-test={`dhis2-row-actions-${a.appKey}`}>
                        <RowMenu
                          items={[
                            { label: 'Open',
                              onSelect: () => {
                                window.open(deepLink,
                                  '_blank', 'noopener,noreferrer');
                              } },
                            { label: 'Uninstall',
                              onSelect: () => { void onDeleteDhis2(a); },
                              danger: true },
                          ]}
                        />
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </>
        )}

        {upgradeFor && (
          <form
            onSubmit={onUpgrade}
            data-test="upgrade-form"
            style={{ marginTop: 16, border: '1px solid var(--der-border)',
                     borderRadius: 6, padding: 12 }}
          >
            <div style={{ fontWeight: 600, marginBottom: 8 }}>
              Upgrade {upgradeFor}
            </div>
            <div style={{ display: 'grid',
                          gridTemplateColumns: '1fr 1fr', gap: 12 }}>
              <div>
                <label className="ea-label" htmlFor="upgrade-version">New version</label>
                <input
                  id="upgrade-version"
                  className="ea-input"
                  value={upgradeVersion}
                  onChange={(e: ChangeEvent<HTMLInputElement>) => setUpgradeVersion(e.target.value)}
                  required
                  data-test="upgrade-version"
                  style={{ width: '100%' }}
                />
              </div>
              <div>
                <label className="ea-label" htmlFor="upgrade-requires">Requires DER API</label>
                <input
                  id="upgrade-requires"
                  className="ea-input"
                  value={upgradeRequires}
                  onChange={(e) => setUpgradeRequires(e.target.value)}
                  required
                  data-test="upgrade-requires"
                  style={{ width: '100%' }}
                />
              </div>
              <div>
                <label className="ea-label" htmlFor="upgrade-file">Bundle file</label>
                <input
                  id="upgrade-file"
                  ref={upgradeFileRef}
                  type="file"
                  data-test="upgrade-file"
                  style={{ width: '100%' }}
                />
              </div>
            </div>
            <div style={{ marginTop: 12 }}>
              <button
                type="submit"
                className="ea-btn ea-btn--primary"
                disabled={upgradeBusy}
                data-test="upgrade-submit-btn"
              >
                {upgradeBusy ? 'Upgrading...' : 'Upgrade'}
              </button>
              <button
                type="button"
                className="ea-btn"
                onClick={resetUpgradeForm}
                style={{ marginLeft: 8 }}
                data-test="upgrade-cancel-btn"
              >
                Cancel
              </button>
            </div>
          </form>
        )}
      </Panel>
      ) : (
      <Panel
        title="DHIS2 App Hub"
        action={
          <div style={{ display: 'flex', gap: 8, alignItems: 'center' }}>
            <button
              type="button"
              className="ea-btn ea-btn--ghost ea-btn--sm"
              data-test="apphub-refresh-btn"
              onClick={() => void reloadHub()}
              disabled={hubLoading}
            >
              {hubLoading ? 'Refreshing...' : 'Refresh'}
            </button>
            <button
              type="button"
              className="ea-btn ea-btn--ghost ea-btn--sm"
              onClick={() => setHubOpen(false)}
            >
              ← Installed apps
            </button>
          </div>
        }
      >
        <div data-test="apphub-section">
          <p className="ea-text-muted" style={{ marginTop: 0 }}>
            Browse compatible apps from the public DHIS2 App Hub and install them onto this DER edge server.
          </p>
          {msg && (
            <div
              className={msg.kind === 'err' ? 'ea-notice ea-notice--error' : 'ea-notice ea-notice--ok'}
              role="status"
              data-test="app-catalogue-msg"
              style={{ padding: '8px 12px', marginBottom: 12 }}
            >
              {msg.text}
            </div>
          )}
          {hubError && (
            <div
              className="ea-callout ea-callout--danger"
              role="alert"
              data-test="apphub-error"
              style={{ marginBottom: 10 }}
            >
              {hubError}
            </div>
          )}
          {hubLoading && !hubError && (
            <div className="ea-text-muted" data-test="apphub-loading">
              Loading App Hub catalogue...
            </div>
          )}
          {!hubLoading && !hubError && hubApps.length === 0 && (
            <div className="ea-text-muted" data-test="apphub-empty">
              No compatible apps from App Hub for this DHIS2 version.
            </div>
          )}
          {hubApps.length > 0 && (
            <div className="ea-table-wrap">
              <table
                className="ea-table ea-table--dense ea-table--nowrap"
                data-test="apphub-table"
                style={{ width: '100%' }}
              >
                <thead>
                  <tr>
                    <th scope="col">App name</th>
                    <th scope="col" className="ea-col-w-140">App key</th>
                    <th scope="col" className="ea-col-w-110">Available</th>
                    <th scope="col" className="ea-col-w-110">Installed</th>
                    <th scope="col" className="ea-col-w-140 ea-text-right">Action</th>
                  </tr>
                </thead>
                <tbody>
                  {hubApps.map((row) => {
                    const installing = hubInstallingKey === row.appKey;
                    const alreadyAtThis = row.installedVersion === row.version;
                    const label = row.installedVersion
                      ? (alreadyAtThis ? 'Installed'
                                        : `Upgrade to ${row.version}`)
                      : 'Install';
                    return (
                      <tr key={row.appKey}
                          data-test={`apphub-row-${row.appKey}`}>
                        <td className="ea-fw-medium">
                          {row.displayName}
                        </td>
                        <td className="ea-mono ea-text-xs ea-text-muted">
                          {row.appKey}
                        </td>
                        <td className="ea-mono ea-text-xs">{row.version}</td>
                        <td className="ea-mono ea-text-xs">
                          {row.installedVersion ?? '—'}
                        </td>
                        <td className="ea-text-right">
                          <button
                            type="button"
                            className="ea-btn ea-btn--primary ea-btn--sm"
                            onClick={() => void onInstallFromHub(row)}
                            disabled={installing || alreadyAtThis}
                            data-test={`apphub-install-btn-${row.appKey}`}
                          >
                            {installing ? 'Installing…' : label}
                          </button>
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>
          )}
        </div>
      </Panel>
      )}
    </div>
  );
}
