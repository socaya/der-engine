import { useCallback, useEffect, useRef, useState } from 'react';
import { ScreenCard, StatusPill } from '../shell/ScreenCard';
import { enqueue, listAll, remove, type QueueEntry } from '../offline/queue';
import { drainOfflineQueue } from '../offline/replay';
import { useOnlineStatus } from '../offline/useOnlineStatus';
import {
  downloadVaultFile,
  getVaultStatus,
  importVaultEntries,
  linkVaultFolder,
  parseVaultJson,
  readFromVaultFolder,
  unlinkVaultFolder,
  type VaultStatus,
} from '../offline/vault';

/**
 * Operator-facing view of the offline capture queue + DER Offline
 * Storage Vault (OS folder mirror + portable backup/restore).
 */
export function OfflineQueue(): JSX.Element {
  const online = useOnlineStatus();
  const [entries, setEntries] = useState<QueueEntry[]>([]);
  const [draining, setDraining] = useState(false);
  const [status, setStatus] = useState<string | null>(null);
  const [vault, setVault] = useState<VaultStatus | null>(null);
  const fileInputRef = useRef<HTMLInputElement | null>(null);

  const refresh = useCallback(async (): Promise<void> => {
    try {
      const [all, vs] = await Promise.all([listAll(), getVaultStatus()]);
      setEntries(all);
      setVault(vs);
    } catch {
      /* queue briefly unavailable (upgrade in progress) */
    }
  }, []);

  useEffect(() => {
    void refresh();
    const id = window.setInterval(() => { void refresh(); }, 2000);
    return () => { window.clearInterval(id); };
  }, [refresh]);

  const onDrain = useCallback(async (): Promise<void> => {
    setDraining(true);
    setStatus(null);
    try {
      const n = await drainOfflineQueue();
      setStatus(`Drained ${n} entr${n === 1 ? 'y' : 'ies'}.`);
      await refresh();
    } catch (err) {
      setStatus(`Drain failed: ${(err as Error).message}`);
    } finally { setDraining(false); }
  }, [refresh]);

  const onDiscard = useCallback(async (id: number): Promise<void> => {
    if (!window.confirm(
      'Discard this queued submission?\n\nThe captured value will not be sent '
      + 'to DHIS2. This cannot be undone.')) return;
    await remove(id);
    await refresh();
  }, [refresh]);

  const onLinkFolder = useCallback(async (): Promise<void> => {
    try {
      const vs = await linkVaultFolder(entries);
      setVault(vs);
      setStatus(`Linked OS backup folder "${vs.folderName ?? 'selected'}" and mirrored ${entries.length} record(s).`);
    } catch (err) {
      if ((err as Error).name !== 'AbortError') {
        setStatus(`Could not link folder: ${(err as Error).message}`);
      }
    }
  }, [entries]);

  const onUnlinkFolder = useCallback(async (): Promise<void> => {
    await unlinkVaultFolder();
    setVault(await getVaultStatus());
    setStatus('Unlinked OS backup folder (files on disk were kept).');
  }, []);

  const onRestoreFromFolder = useCallback(async (): Promise<void> => {
    try {
      const incoming = await readFromVaultFolder();
      const existing = await listAll();
      const res = await importVaultEntries(incoming, existing, enqueue);
      setStatus(`Restored ${res.restored} record(s) from OS vault folder (${res.skipped} already queued).`);
      await refresh();
    } catch (err) {
      if ((err as Error).name !== 'AbortError') {
        setStatus(`Folder restore failed: ${(err as Error).message}`);
      }
    }
  }, [refresh]);

  const onImportFile = useCallback(async (file: File): Promise<void> => {
    try {
      const text = await file.text();
      const incoming = parseVaultJson(text);
      const existing = await listAll();
      const res = await importVaultEntries(incoming, existing, enqueue);
      setStatus(`Imported ${res.restored} record(s) from ${file.name} (${res.skipped} skipped as duplicates).`);
      await refresh();
    } catch (err) {
      setStatus(`Import failed: ${(err as Error).message}`);
    }
  }, [refresh]);

  // PWA File Handling API: when the operator double-clicks a `.dervault`
  // file on the OS desktop, the installed DER Client PWA opens here and
  // automatically restores the vault contents.
  useEffect(() => {
    const lq = (window as unknown as {
      launchQueue?: {
        setConsumer: (fn: (params: { files?: Array<{ getFile: () => Promise<File> }> }) => void) => void;
      };
    }).launchQueue;
    if (!lq) return;
    lq.setConsumer((params) => {
      const handles = params.files ?? [];
      void (async () => {
        for (const h of handles) {
          const f = await h.getFile();
          await onImportFile(f);
        }
      })();
    });
  }, [onImportFile]);

  return (
    <ScreenCard
      title="Offline queue"
      actions={
        <StatusPill tone={online ? 'success' : 'warning'}>
          {online ? 'online' : 'offline'}
        </StatusPill>
      }
    >
      <p style={{ marginTop: 0, color: 'var(--der-ink-500)', fontSize: 'var(--fs-md)' }}>
        Submissions and peer handoffs that couldn&apos;t reach DER Server are
        persisted in FIFO order and replay automatically when DER Server returns.
      </p>

      {/* ── Local Storage Vault (Survives Browser Storage Clear) ── */}
      <div style={vaultBox} data-test="offline-vault-box">
        <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', flexWrap: 'wrap', gap: 10 }}>
          <div>
            <strong style={{ fontSize: 'var(--fs-md)', color: 'var(--der-ink-900)' }}>DER Storage Vault</strong>
            <div style={{ fontSize: 'var(--fs-sm)', color: 'var(--der-ink-500)', marginTop: 3 }}>
              {vault?.linked
                ? `Active OS folder "${vault.folderName}" — all client storage (.dervault) survives browser data clear`
                : vault?.opfsAvailable
                  ? 'Active in browser OPFS — link an OS folder so .dervault files survive clearing browser storage.'
                  : 'Mirror unsynced captures to an OS folder or export a .dervault backup file.'}
            </div>
            {vault && vault.files.length > 0 && (
              <div style={{ fontSize: 'var(--fs-xs)', color: 'var(--der-ink-500)', marginTop: 4 }} data-test="vault-files-list">
                Vault files: {vault.files.join(', ')}
              </div>
            )}
          </div>
          <div style={{ display: 'flex', alignItems: 'center', gap: 8, flexWrap: 'wrap' }}>
            {vault?.supported && !vault.linked && (
              <button type="button" style={secondaryBtn}
                      data-test="vault-link-folder"
                      onClick={() => { void onLinkFolder(); }}>
                Link OS folder
              </button>
            )}
            {vault?.supported && vault.linked && (
              <button type="button" style={secondaryBtn}
                      data-test="vault-unlink-folder"
                      onClick={() => { void onUnlinkFolder(); }}>
                Unlink folder
              </button>
            )}
            {vault?.supported && (
              <button type="button" style={secondaryBtn}
                      data-test="vault-restore-folder"
                      onClick={() => { void onRestoreFromFolder(); }}>
                Restore from folder
              </button>
            )}
            <button type="button" style={secondaryBtn}
                    data-test="vault-export-file"
                    disabled={entries.length === 0}
                    onClick={() => {
                      downloadVaultFile(entries);
                      setStatus(`Exported ${entries.length} record(s) to a local vault file.`);
                    }}>
              Export backup
            </button>
            <button type="button" style={secondaryBtn}
                    data-test="vault-import-file"
                    onClick={() => fileInputRef.current?.click()}>
              Import backup
            </button>
            <input ref={fileInputRef}
                   type="file"
                   accept=".dervault,application/vnd.der.vault,.json"
                   style={{ display: 'none' }}
                   onChange={(e) => {
                     const f = e.target.files?.[0];
                     if (f) void onImportFile(f);
                     e.target.value = '';
                   }} />
          </div>
        </div>
      </div>

      <div style={actionsRow}>
        <button type="button"
                data-test="queue-drain"
                onClick={() => { void onDrain(); }}
                disabled={draining || entries.length === 0}
                style={primaryBtn}>
          {draining ? 'Draining…' : 'Drain now'}
        </button>
        {status && (
          <span style={{ color: 'var(--der-ink-700)', fontSize: 'var(--fs-sm)' }}
                data-test="queue-status">{status}</span>
        )}
      </div>

      {entries.length === 0 ? (
        <p style={emptyState} data-test="queue-empty">
          The queue is empty — every submission has synced.
        </p>
      ) : (
        <table style={table} data-test="queue-table">
          <thead>
            <tr>
              <th style={th}>Kind</th>
              <th style={th}>URL</th>
              <th style={th}>Created</th>
              <th style={th}>Attempts</th>
              <th style={th}>Last error</th>
              <th style={th} />
            </tr>
          </thead>
          <tbody>
            {entries.map((e) => (
              <tr key={e.id} data-test="queue-row">
                <td style={td}>{e.kind}</td>
                <td style={td}><code>{e.method} {e.url}</code></td>
                <td style={td}>{new Date(e.createdAt).toLocaleString()}</td>
                <td style={td}>{e.attempts}</td>
                <td style={td}>
                  {e.lastError ?? <span style={{ color: '#9aa3b0' }}>—</span>}
                </td>
                <td style={td}>
                  <button type="button"
                          onClick={() => { void onDiscard(e.id); }}
                          style={linkBtn}
                          data-test="queue-discard">
                    Discard
                  </button>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </ScreenCard>
  );
}

const vaultBox = {
  padding: '14px 16px',
  background: 'var(--der-surface-raised)',
  border: '1px solid var(--der-border-subtle)',
  borderRadius: 'var(--r-md)',
  marginBottom: 16,
} as const;

const actionsRow = {
  display: 'flex', alignItems: 'center', gap: 12,
  margin: '16px 0',
} as const;

const primaryBtn = {
  padding: '8px 16px', minHeight: 38, border: '1px solid var(--der-primary-ink)',
  background: 'var(--der-primary)', color: '#fff',
  borderRadius: 'var(--r-sm)', fontSize: 'var(--fs-md)', fontWeight: 500, cursor: 'pointer',
} as const;

const secondaryBtn = {
  padding: '7px 14px', minHeight: 36, border: '1px solid var(--der-border)',
  background: 'var(--der-surface)', color: 'var(--der-ink-900)',
  borderRadius: 'var(--r-sm)', fontSize: 'var(--fs-sm)', fontWeight: 500, cursor: 'pointer',
} as const;

const linkBtn = {
  padding: 0, border: 'none', background: 'transparent',
  color: 'var(--der-danger-ink)', fontSize: 'var(--fs-sm)', cursor: 'pointer',
  textDecoration: 'underline',
} as const;

const emptyState = {
  marginTop: 24, padding: '32px 16px', textAlign: 'center' as const,
  color: 'var(--der-ink-500)', fontSize: 'var(--fs-md)',
  background: 'var(--der-surface)', border: '1px dashed var(--der-border)', borderRadius: 'var(--r-md)',
};

const table = {
  width: '100%', borderCollapse: 'collapse' as const,
  fontSize: 'var(--fs-md)', marginTop: 8,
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
  verticalAlign: 'top' as const,
  color: 'var(--der-ink-900)',
};
