import { useCallback, useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { ScreenCard, StatusPill } from '../shell/ScreenCard';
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
 * Dedicated, DER-exclusive storage management surface unifying:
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

  const tierTone = report?.vault.linked
    ? 'success'
    : report?.vault.opfsAvailable
      ? 'warning'
      : 'neutral';
  const tierLabel = report?.vault.linked
    ? `OS Vault: ${report.vault.folderName}`
    : report?.vault.opfsAvailable
      ? 'OPFS Vault'
      : 'Memory fallback';

  return (
    <ScreenCard
      title={DER_STORAGE_BRAND}
      actions={
        <StatusPill tone={tierTone}>{tierLabel}</StatusPill>
      }
    >
      <p style={{ marginTop: 0, color: 'var(--der-ink-500)', fontSize: 'var(--fs-md)' }}>
        Dedicated offline storage engine built exclusively for DER Client
        (<code>{DER_STORAGE_APP_ID}</code> · container <code>{DER_STORAGE_CONTAINER_MAGIC}*</code> ·
        MIME <code>{DER_STORAGE_MIME}</code>). Persists offline captures, P2P metadata,
        device identity, session state, and app caches so field data survives server
        outages and browser storage clears.
      </p>

      {/* ── Vault Controls ── */}
      <div style={panel} data-test="der-storage-controls">
        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: 10 }}>
          <div>
            <strong style={{ fontSize: 'var(--fs-md)', color: 'var(--der-ink-900)' }}>DER Storage Vault configuration</strong>
            <div style={{ fontSize: 'var(--fs-sm)', color: 'var(--der-ink-500)', marginTop: 3 }}>
              {report?.vault.linked
                ? `Active OS folder "${report.vault.folderName}" — all .dervault files write directly to disk.`
                : 'Link a local OS folder so all .dervault files survive browser storage wipes.'}
            </div>
          </div>
          <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
            {report?.vault.supported && (
              <button type="button" style={primaryBtn}
                      data-test="storage-configure-vault"
                      disabled={busy !== null}
                      onClick={() => { void onConfigure(); }}>
                {busy === 'configure'
                  ? 'Configuring…'
                  : report.vault.linked ? 'Change vault folder' : 'Configure vault folder'}
              </button>
            )}
            {report?.vault.linked && (
              <>
                <button type="button" style={secondaryBtn}
                        data-test="storage-hydrate-vault"
                        disabled={busy !== null}
                        onClick={() => { void onHydrate(); }}>
                  {busy === 'hydrate' ? 'Restoring…' : 'Restore from vault'}
                </button>
                <button type="button" style={secondaryBtn}
                        data-test="storage-unlink-vault"
                        disabled={busy !== null}
                        onClick={() => { void onUnlink(); }}>
                  Unlink folder
                </button>
              </>
            )}
            <button type="button" style={secondaryBtn}
                    data-test="storage-export-vault"
                    disabled={!report || report.outbox.total === 0}
                    onClick={() => { void onExport(); }}>
              Export .dervault
            </button>
            <button type="button" style={secondaryBtn}
                    data-test="storage-import-vault"
                    onClick={() => fileInputRef.current?.click()}>
              Import .dervault
            </button>
            <input ref={fileInputRef}
                   type="file"
                   accept=".dervault,application/vnd.der.vault"
                   style={{ display: 'none' }}
                   onChange={(e) => {
                     const f = e.target.files?.[0];
                     if (f) void onImportFile(f);
                     e.target.value = '';
                   }} />
          </div>
        </div>
        {notice && (
          <div style={{ marginTop: 10, fontSize: 'var(--fs-sm)', color: 'var(--der-primary-ink)' }} data-test="storage-notice">
            {notice}
          </div>
        )}
      </div>

      {/* ── Storage Subsystems Summary ── */}
      {report && (
        <div style={grid} data-test="der-storage-summary">
          <div style={statBox}>
            <div style={statLabel}>Offline outbox</div>
            <div style={statValue}>{report.outbox.total}</div>
            <div style={statMeta}>
              Agg {report.outbox.aggregate} · Event {report.outbox.event} · Tracker {report.outbox.tracker} · Peer {report.outbox.peerHandoff}
            </div>
            <div style={{ marginTop: 6 }}>
              <Link to="/queue" style={inlineLink}>Open offline queue →</Link>
            </div>
          </div>

          <div style={statBox}>
            <div style={statLabel}>P2P / Offline metadata</div>
            <div style={statValue}>{report.metadata.itemCount.toLocaleString()}</div>
            <div style={statMeta}>
              {report.metadata.snapshotId !== null
                ? `Snapshot #${report.metadata.snapshotId} · ${report.metadata.resourceCount} resource type(s)`
                : 'No metadata cached in vault yet'}
            </div>
          </div>

          <div style={statBox}>
            <div style={statLabel}>App &amp; API continuity cache</div>
            <div style={statValue}>
              {(report.continuity.dbeShellCacheEntries + report.continuity.dbeApiMirrorEntries).toLocaleString()}
            </div>
            <div style={statMeta}>
              Shell/apps {report.continuity.dbeShellCacheEntries} · API mirror {report.continuity.dbeApiMirrorEntries}
            </div>
          </div>

          <div style={statBox}>
            <div style={statLabel}>Browser persistence</div>
            <div style={statValue}>{report.browser.persistent ? 'Granted' : 'Best-effort'}</div>
            <div style={statMeta}>
              {report.browser.quota > 0
                ? `${Math.round(report.browser.usage / 1024)} KB of ${Math.round(report.browser.quota / 1_048_576)} MB`
                : 'Quota not reported'}
            </div>
          </div>
        </div>
      )}

      {/* ── Vault Files Inventory ── */}
      {report && (
        <>
          <h3 style={sectionHeading}>DER Vault containers</h3>
          <table style={table} data-test="der-storage-files">
            <thead>
              <tr>
                <th style={th}>Container file</th>
                <th style={th}>Store</th>
                <th style={th}>Purpose</th>
                <th style={th}>Status</th>
              </tr>
            </thead>
            <tbody>
              {report.files.map((f) => (
                <tr key={f.filename}>
                  <td style={td}><code>{f.filename}</code></td>
                  <td style={td}>{f.label}</td>
                  <td style={td}>{f.purpose}</td>
                  <td style={td}>
                    <StatusPill tone={f.present ? 'success' : 'neutral'}>
                      {f.present ? 'active' : 'empty'}
                    </StatusPill>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </>
      )}

      {/* ── Browser & App SDK API ── */}
      <h3 style={sectionHeading}>Browser &amp; App SDK API</h3>
      <div style={panel} data-test="der-storage-api-info">
        <div style={{ fontSize: 'var(--fs-sm)', color: 'var(--der-ink-700)', lineHeight: 1.6 }}>
          DER Client and DER-dispatched apps access this module exclusively via
          {' '}<code>window.derStorage</code> (or <code>useStorage()</code> from <code>@der/app-sdk</code>):
          <ul style={{ margin: '6px 0 0', paddingLeft: 18 }}>
            <li><code>await window.derStorage.report()</code> — full storage posture across Vault, Outbox, Metadata, and Cache</li>
            <li><code>await window.derStorage.configure()</code> — link OS Vault folder and hydrate existing <code>.dervault</code> files</li>
            <li><code>await window.derStorage.set(namespace, key, value)</code> / <code>get(namespace, key)</code> — DER-only namespaced KV store</li>
            <li><code>await window.derStorage.metadata.read()</code> / <code>queue.list()</code> / <code>session.read()</code> / <code>device.read()</code></li>
          </ul>
        </div>
      </div>
    </ScreenCard>
  );
}

const panel = {
  padding: '14px 16px',
  background: 'var(--der-surface-raised)',
  border: '1px solid var(--der-border-subtle)',
  borderRadius: 'var(--r-md)',
  marginBottom: 18,
} as const;

const grid = {
  display: 'grid',
  gridTemplateColumns: 'repeat(auto-fit, minmax(210px, 1fr))',
  gap: 14,
  marginBottom: 20,
} as const;

const statBox = {
  padding: '14px 16px',
  background: 'var(--der-surface)',
  border: '1px solid var(--der-border-subtle)',
  borderRadius: 'var(--r-md)',
} as const;

const statLabel = {
  fontSize: 'var(--fs-xs)',
  fontWeight: 600,
  textTransform: 'uppercase' as const,
  letterSpacing: '0.04em',
  color: 'var(--der-ink-500)',
} as const;

const statValue = {
  fontSize: 'var(--fs-xl)',
  fontWeight: 700,
  color: 'var(--der-ink-900)',
  marginTop: 6,
} as const;

const statMeta = {
  fontSize: 'var(--fs-xs)',
  color: 'var(--der-ink-500)',
  marginTop: 4,
} as const;

const sectionHeading = {
  margin: '20px 0 10px',
  fontSize: 'var(--fs-md)',
  fontWeight: 600,
  color: 'var(--der-ink-900)',
} as const;

const primaryBtn = {
  padding: '8px 16px', minHeight: 38, border: '1px solid var(--der-primary-ink)',
  background: 'var(--der-primary)', color: '#fff',
  borderRadius: 'var(--r-sm)', fontSize: 'var(--fs-sm)', fontWeight: 500, cursor: 'pointer',
} as const;

const secondaryBtn = {
  padding: '7px 14px', minHeight: 36, border: '1px solid var(--der-border)',
  background: 'var(--der-surface)', color: 'var(--der-ink-900)',
  borderRadius: 'var(--r-sm)', fontSize: 'var(--fs-sm)', fontWeight: 500, cursor: 'pointer',
} as const;

const inlineLink = {
  color: 'var(--der-primary)',
  fontSize: 'var(--fs-sm)',
  textDecoration: 'none',
  fontWeight: 600,
} as const;

const table = {
  width: '100%', borderCollapse: 'collapse' as const,
  fontSize: 'var(--fs-md)', marginBottom: 10,
};

const th = {
  textAlign: 'left' as const,
  padding: '10px 12px',
  borderBottom: '1px solid var(--der-border)',
  color: 'var(--der-ink-500)', fontWeight: 600,
  letterSpacing: '0.03em', textTransform: 'uppercase' as const,
  fontSize: 'var(--fs-xs)',
};

const td = {
  padding: '10px 12px',
  borderBottom: '1px solid var(--der-border-subtle)',
  verticalAlign: 'middle' as const,
  color: 'var(--der-ink-900)',
};
