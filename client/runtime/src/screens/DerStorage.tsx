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

type StorageTab = 'overview' | 'containers';

export function DerStorage(): JSX.Element {
  const [report, setReport] = useState<DerStorageReport | null>(null);
  const [busy, setBusy] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [tab, setTab] = useState<StorageTab>('overview');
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
        ? ` Restored ${hydrated.queueRestored} pending record(s).`
        : '';
      setNotice(`Linked to "${status.folderName ?? 'selected folder'}".${restored}`);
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
      setNotice('Unlinked OS vault folder.');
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
        `Restored ${res.queueRestored} record(s) (${res.queueSkipped} already queued).`,
      );
      await refresh();
    } catch (err) {
      setNotice(`Restore failed: ${(err as Error).message}`);
    } finally {
      setBusy(null);
    }
  }, [refresh]);

  const onExport = useCallback(async (): Promise<void> => {
    const count = await derStorage.queue.exportFile();
    setNotice(`Exported ${count} record(s) to .dervault.`);
  }, []);

  const onImportFile = useCallback(async (file: File): Promise<void> => {
    try {
      const text = await file.text();
      const incoming = parseVaultJson(text);
      const existing = await listAll();
      const res = await importVaultEntries(incoming, existing, enqueue);
      setNotice(`Imported ${res.restored} record(s) from ${file.name} (${res.skipped} skipped).`);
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
                {busy === 'hydrate' ? 'Restoring…' : 'Restore'}
              </Button>
              <Button
                secondary
                small
                dataTest="storage-unlink-vault"
                disabled={busy !== null}
                onClick={() => { void onUnlink(); }}
              >
                Unlink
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
            Export
          </Button>
          <Button
            secondary
            small
            dataTest="storage-import-vault"
            onClick={() => fileInputRef.current?.click()}
          >
            Import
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
        <p data-test="storage-notice" style={{ margin: 0, fontSize: 14, color: 'var(--der-ink-900)' }}>
          {notice}
        </p>
      )}

      <nav className="der-tabs" role="tablist" aria-label="DER Storage sections">
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'overview'}
          className={`der-tab${tab === 'overview' ? ' der-tab--active' : ''}`}
          onClick={() => setTab('overview')}
        >
          Overview
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'containers'}
          className={`der-tab${tab === 'containers' ? ' der-tab--active' : ''}`}
          onClick={() => setTab('containers')}
        >
          Vault containers ({report?.files.length ?? 0})
        </button>
      </nav>

      {report && tab === 'overview' && (
        <section className="der-panel" data-test="der-storage-summary">
          <dl className="der-kv-list">
            <div className="der-kv-row">
              <dt>Storage tier</dt>
              <dd>
                <span className={`der-pill ${tierClass}`}>{tierLabel}</span>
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
                  ? `${Math.round(report.browser.usage / 1024).toLocaleString()} KB / ${Math.round(report.browser.quota / 1_048_576).toLocaleString()} MB`
                  : '—'}
              </dd>
            </div>
            <div className="der-kv-row">
              <dt>Offline outbox</dt>
              <dd>
                <strong>{report.outbox.total.toLocaleString()}</strong>
                <span style={{ color: 'var(--der-ink-500)', fontSize: 13 }}>
                  (Agg {report.outbox.aggregate} · Event {report.outbox.event} · Tracker {report.outbox.tracker} · Peer {report.outbox.peerHandoff})
                </span>
                <Link to="/queue" className="der-row-link">
                  Open queue →
                </Link>
              </dd>
            </div>
            <div className="der-kv-row">
              <dt>Cached metadata</dt>
              <dd>
                <strong>{report.metadata.itemCount.toLocaleString()}</strong> items
                {report.metadata.snapshotId !== null && (
                  <span style={{ color: 'var(--der-ink-500)', fontSize: 13 }}>
                    (Snapshot #{report.metadata.snapshotId} · {report.metadata.resourceCount} types)
                  </span>
                )}
              </dd>
            </div>
            <div className="der-kv-row">
              <dt>Continuity cache</dt>
              <dd>
                <strong>
                  {(report.continuity.dbeShellCacheEntries + report.continuity.dbeApiMirrorEntries).toLocaleString()}
                </strong> entries
                <span style={{ color: 'var(--der-ink-500)', fontSize: 13 }}>
                  (Shell {report.continuity.dbeShellCacheEntries.toLocaleString()} · API mirror {report.continuity.dbeApiMirrorEntries.toLocaleString()})
                </span>
              </dd>
            </div>
            <div className="der-kv-row">
              <dt>Container spec</dt>
              <dd>
                <span className="der-code-chip">
                  {DER_STORAGE_APP_ID} · {DER_STORAGE_CONTAINER_MAGIC}* · {DER_STORAGE_MIME}
                </span>
              </dd>
            </div>
          </dl>
        </section>
      )}

      {report && tab === 'containers' && (
        <section className="der-panel">
          <table data-test="der-storage-files">
            <thead>
              <tr>
                <th style={{ textAlign: 'left', width: '24%' }}>Container file</th>
                <th style={{ textAlign: 'left', width: '18%' }}>Store</th>
                <th style={{ textAlign: 'left' }}>Purpose</th>
                <th style={{ textAlign: 'left', width: '100px' }}>Status</th>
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
    </div>
  );
}
