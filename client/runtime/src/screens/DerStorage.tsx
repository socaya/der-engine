import { useCallback, useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { Button } from '@dhis2/ui';
import {
  DER_STORAGE_APP_ID,
  DER_STORAGE_BRAND,
  DER_STORAGE_CONTAINER_MAGIC,
  DER_STORAGE_MIME,
  derStorage,
  type DerStorageReport,
} from '../storage';
import { importVaultEntries, parseVaultJson } from '../offline/vault';
import { enqueue, listAll } from '../offline/queue';

/**
 * DER Storage Module screen (`/storage`).
 *
 * Full-width, soft editorial layout unifying:
 *   - DER Storage Vault (`.dervault` / `.derwal` files in OS Folder + OPFS)
 *   - Offline Capture Outbox (aggregate, event, tracker, peer handoffs)
 *   - DHIS2 P2P / Offline Metadata Vault
 *   - App Shell & API Continuity Cache
 *   - Browser & App SDK API (`window.derStorage`, `@der/app-sdk` `useStorage()`)
 */
export function DerStorage(): JSX.Element {
  const [report, setReport] = useState<DerStorageReport | null>(null);
  const [busy, setBusy] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const fileInputRef = useRef<HTMLInputElement | null>(null);

  const refresh = useCallback(async (): Promise<void> => {
    try {
      setReport(await derStorage.report());
    } catch {
      // Transient storage read error; retain last snapshot.
    }
  }, []);

  useEffect(() => {
    void refresh();
    const off = derStorage.subscribe(() => { void refresh(); });
    const id = window.setInterval(() => { void refresh(); }, 4000);
    return () => { off(); window.clearInterval(id); };
  }, [refresh]);

  const onConfigure = useCallback(async (): Promise<void> => {
    setBusy('configure');
    setNotice(null);
    try {
      const { status, hydrated } = await derStorage.configure();
      const restored = hydrated.queueRestored > 0
        ? ` Restored ${hydrated.queueRestored} pending record(s) from vault.`
        : '';
      setNotice(`DER Storage Vault linked to "${status.folderName ?? 'selected folder'}".${restored}`);
      await refresh();
    } catch (err) {
      if ((err as Error).name !== 'AbortError') {
        setNotice(`Could not configure vault folder: ${(err as Error).message}`);
      }
    } finally {
      setBusy(null);
    }
  }, [refresh]);

  const onUnlink = useCallback(async (): Promise<void> => {
    setBusy('unlink');
    setNotice(null);
    try {
      await derStorage.unlink();
      setNotice('Unlinked OS vault folder (existing .dervault files on disk were preserved).');
      await refresh();
    } finally {
      setBusy(null);
    }
  }, [refresh]);

  const onHydrate = useCallback(async (): Promise<void> => {
    setBusy('hydrate');
    setNotice(null);
    try {
      const res = await derStorage.hydrate();
      setNotice(
        `Hydrated from DER Vault: ${res.queueRestored} outbox record(s) restored`
        + ` (${res.queueSkipped} already queued).`,
      );
      await refresh();
    } catch (err) {
      setNotice(`Hydration failed: ${(err as Error).message}`);
    } finally {
      setBusy(null);
    }
  }, [refresh]);

  const onExport = useCallback(async (): Promise<void> => {
    const count = await derStorage.queue.exportFile();
    setNotice(`Exported ${count} outbox record(s) to a DER-only .dervault file.`);
  }, []);

  const onImportFile = useCallback(async (file: File): Promise<void> => {
    try {
      const text = await file.text();
      const incoming = parseVaultJson(text);
      const existing = await listAll();
      const res = await importVaultEntries(incoming, existing, enqueue);
      setNotice(`Imported ${res.restored} record(s) from ${file.name} (${res.skipped} duplicate(s) skipped).`);
      await refresh();
    } catch (err) {
      setNotice(`Import failed: ${(err as Error).message}`);
    }
  }, [refresh]);

  const tierClass = report?.vault.linked
    ? 'der-pill--ok'
    : report?.vault.opfsAvailable
      ? 'der-pill--warn'
      : 'der-pill--neutral';
  const tierLabel = report?.vault.linked
    ? `OS Vault (${report.vault.folderName})`
    : report?.vault.opfsAvailable
      ? 'OPFS Vault'
      : 'Memory fallback';

  return (
    <div className="der-pro-page">
      <header className="der-pro-header">
        <div className="der-pro-header__text">
          <div className="der-pro-header__title-row">
            <h1 className="der-pro-header__title">{DER_STORAGE_BRAND}</h1>
            <span className={`der-pill ${tierClass}`}>{tierLabel}</span>
          </div>
          <p className="der-pro-header__sub">
            Local offline storage engine for DER Client. Persists pending captures,
            cached DHIS2 metadata, device identity, and app shells so field work survives
            server outages and browser storage clears.
          </p>
        </div>

        <div className="der-pro-header__actions" data-test="der-storage-controls">
          {report?.vault.supported && (
            <Button
              primary
              small
              dataTest="storage-configure-vault"
              disabled={busy !== null}
              onClick={() => { void onConfigure(); }}
            >
              {busy === 'configure'
                ? 'Configuring…'
                : report.vault.linked ? 'Change vault folder' : 'Configure vault folder'}
            </Button>
          )}
          {report?.vault.linked && (
            <>
              <Button
                secondary
                small
                dataTest="storage-hydrate-vault"
                disabled={busy !== null}
                onClick={() => { void onHydrate(); }}
              >
                {busy === 'hydrate' ? 'Restoring…' : 'Restore from vault'}
              </Button>
              <Button
                secondary
                small
                dataTest="storage-unlink-vault"
                disabled={busy !== null}
                onClick={() => { void onUnlink(); }}
              >
                Unlink folder
              </Button>
            </>
          )}
          <Button
            secondary
            small
            dataTest="storage-export-vault"
            disabled={!report || report.outbox.total === 0}
            onClick={() => { void onExport(); }}
          >
            Export .dervault
          </Button>
          <Button
            secondary
            small
            dataTest="storage-import-vault"
            onClick={() => fileInputRef.current?.click()}
          >
            Import .dervault
          </Button>
          <input
            ref={fileInputRef}
            type="file"
            accept=".dervault,application/vnd.der.vault"
            style={{ display: 'none' }}
            onChange={(e) => {
              const f = e.target.files?.[0];
              if (f) void onImportFile(f);
              e.target.value = '';
            }}
          />
        </div>
      </header>

      {notice && (
        <p
          data-test="storage-notice"
          style={{
            margin: 0,
            fontSize: 14,
            fontWeight: 500,
            color: 'var(--der-ink-900)',
          }}
        >
          {notice}
        </p>
      )}

      {report && (
        <div className="der-grid-2" data-test="der-storage-summary">
          <section className="der-panel">
            <div className="der-panel__head">
              <div>
                <h2 className="der-panel__title">Vault &amp; browser persistence</h2>
                <p className="der-panel__subtitle">
                  Where offline containers are stored and whether the browser protects them.
                </p>
              </div>
            </div>
            <dl className="der-kv-list">
              <div className="der-kv-row">
                <dt>Storage tier</dt>
                <dd>
                  <span className={`der-pill ${tierClass}`}>{tierLabel}</span>
                  <span className="der-kv-sub">
                    {report.vault.linked
                      ? `All .dervault containers write directly to disk in "${report.vault.folderName}".`
                      : 'Link a local OS folder so .dervault backups survive browser storage wipes.'}
                  </span>
                </dd>
              </div>
              <div className="der-kv-row">
                <dt>Browser persistence</dt>
                <dd>
                  <span className={`der-pill ${report.browser.persistent ? 'der-pill--ok' : 'der-pill--warn'}`}>
                    {report.browser.persistent ? 'Granted' : 'Best-effort'}
                  </span>
                </dd>
              </div>
              <div className="der-kv-row">
                <dt>Browser quota</dt>
                <dd>
                  {report.browser.quota > 0
                    ? `${Math.round(report.browser.usage / 1024).toLocaleString()} KB of ${Math.round(report.browser.quota / 1_048_576).toLocaleString()} MB used`
                    : 'Quota not reported'}
                </dd>
              </div>
              <div className="der-kv-row">
                <dt>Container format</dt>
                <dd>
                  <span className="der-code-chip">
                    {DER_STORAGE_APP_ID} · {DER_STORAGE_CONTAINER_MAGIC}* · {DER_STORAGE_MIME}
                  </span>
                </dd>
              </div>
            </dl>
          </section>

          <section className="der-panel">
            <div className="der-panel__head">
              <div>
                <h2 className="der-panel__title">Offline stores &amp; continuity</h2>
                <p className="der-panel__subtitle">
                  Pending submissions, cached DHIS2 metadata, and app-shell mirrors on this device.
                </p>
              </div>
            </div>
            <dl className="der-kv-list">
              <div className="der-kv-row">
                <dt>Offline outbox</dt>
                <dd>
                  <strong>{report.outbox.total.toLocaleString()}</strong>
                  <Link to="/queue" className="der-row-link">
                    Open offline queue →
                  </Link>
                  <span className="der-kv-sub">
                    Aggregate {report.outbox.aggregate} · Event {report.outbox.event} · Tracker {report.outbox.tracker} · Peer {report.outbox.peerHandoff}
                  </span>
                </dd>
              </div>
              <div className="der-kv-row">
                <dt>P2P / offline metadata</dt>
                <dd>
                  <strong>{report.metadata.itemCount.toLocaleString()}</strong> items
                  <span className="der-kv-sub">
                    {report.metadata.snapshotId !== null
                      ? `Snapshot #${report.metadata.snapshotId} · ${report.metadata.resourceCount} resource type(s)`
                      : 'No metadata cached in vault yet'}
                  </span>
                </dd>
              </div>
              <div className="der-kv-row">
                <dt>Continuity cache</dt>
                <dd>
                  <strong>
                    {(report.continuity.dbeShellCacheEntries + report.continuity.dbeApiMirrorEntries).toLocaleString()}
                  </strong> entries
                  <span className="der-kv-sub">
                    Shell &amp; apps {report.continuity.dbeShellCacheEntries.toLocaleString()} · API mirror {report.continuity.dbeApiMirrorEntries.toLocaleString()}
                  </span>
                </dd>
              </div>
            </dl>
          </section>
        </div>
      )}

      {report && (
        <section className="der-panel">
          <div className="der-panel__head">
            <div>
              <h2 className="der-panel__title">DER Vault containers</h2>
              <p className="der-panel__subtitle">
                Dedicated container files maintained by DER Storage for offline recovery.
              </p>
            </div>
          </div>
          <table data-test="der-storage-files">
            <thead>
              <tr>
                <th style={{ textAlign: 'left' }}>Container file</th>
                <th style={{ textAlign: 'left' }}>Store</th>
                <th style={{ textAlign: 'left' }}>Purpose</th>
                <th style={{ textAlign: 'left' }}>Status</th>
              </tr>
            </thead>
            <tbody>
              {report.files.map((f) => (
                <tr key={f.filename}>
                  <td><span className="der-code-chip">{f.filename}</span></td>
                  <td>{f.label}</td>
                  <td style={{ whiteSpace: 'normal', color: 'var(--der-ink-600)' }}>{f.purpose}</td>
                  <td>
                    <span className={`der-pill ${f.present ? 'der-pill--ok' : 'der-pill--neutral'}`}>
                      {f.present ? 'Active' : 'Empty'}
                    </span>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </section>
      )}

      <details className="der-pro-note" data-test="der-storage-api-info">
        <summary style={{ cursor: 'pointer', fontWeight: 600, color: 'var(--der-ink-700)' }}>
          Developer reference: Browser &amp; App SDK API (window.derStorage)
        </summary>
        <div style={{ marginTop: 10 }}>
          DER Client and DER-dispatched apps access this storage module via{' '}
          <span className="der-code-chip">window.derStorage</span> or{' '}
          <span className="der-code-chip">useStorage()</span> from{' '}
          <span className="der-code-chip">@der/app-sdk</span>:
          <ul style={{ margin: '8px 0 0', paddingLeft: 18 }}>
            <li><span className="der-code-chip">await window.derStorage.report()</span> — full posture across Vault, Outbox, Metadata, and Cache</li>
            <li><span className="der-code-chip">await window.derStorage.configure()</span> — link OS Vault folder and hydrate existing <code>.dervault</code> files</li>
            <li><span className="der-code-chip">await window.derStorage.set(namespace, key, value)</span> / <span className="der-code-chip">get(namespace, key)</span> — DER-only namespaced KV store</li>
            <li><span className="der-code-chip">await window.derStorage.metadata.read()</span> / <span className="der-code-chip">queue.list()</span> / <span className="der-code-chip">session.read()</span> / <span className="der-code-chip">device.read()</span></li>
          </ul>
        </div>
      </details>
    </div>
  );
}
