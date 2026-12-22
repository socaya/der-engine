/**
 * DER Browser Vault API (`window.derVault` & `@der/app-sdk` `useVault`).
 *
 * Single, typed storage interface over the DER Client Vault (`.dervault` /
 * `.derwal` files stored in the operator's linked OS Vault Folder and/or
 * Origin Private File System). Replaces scattered browser localStorage /
 * IndexedDB calls for DER Client screens, dispatched ESM apps, and
 * field diagnostics.
 */
import { enqueue, listAll, type QueueEntry } from './queue';
import {
  clearSessionFromVault,
  downloadVaultFile,
  getVaultStatus,
  importVaultEntries,
  linkVaultFolder,
  readDeviceFromVault,
  readFromVaultFolder,
  readMetadataFromVault,
  readSessionFromVault,
  saveDeviceToVault,
  saveMetadataBatchToVault,
  saveSessionToVault,
  subscribeVaultChange,
  unlinkVaultFolder,
  vaultClearNamespace,
  vaultDelete,
  vaultGet,
  vaultListKeys,
  vaultSet,
  type VaultDeviceRecord,
  type VaultMetadataItem,
  type VaultMetadataStore,
  type VaultSessionRecord,
  type VaultStatus,
} from './vault';

export interface VaultHydrationResult {
  readonly queueRestored: number;
  readonly queueSkipped: number;
  readonly hasSession: boolean;
  readonly hasDevice: boolean;
  readonly hasMetadata: boolean;
}

export interface DerVaultBrowserApi {
  readonly version: 1;
  status(): Promise<VaultStatus>;
  configure(): Promise<{ status: VaultStatus; hydrated: VaultHydrationResult }>;
  unlink(): Promise<void>;
  hydrate(): Promise<VaultHydrationResult>;
  get<T = unknown>(namespace: string, key: string): Promise<T | null>;
  set(namespace: string, key: string, value: unknown): Promise<void>;
  delete(namespace: string, key: string): Promise<void>;
  keys(namespace: string): Promise<string[]>;
  clearNamespace(namespace: string): Promise<void>;
  subscribe(listener: () => void): () => void;
  readonly queue: {
    list(): Promise<QueueEntry[]>;
    exportFile(): Promise<number>;
    restoreFromFolder(): Promise<{ restored: number; skipped: number }>;
  };
  readonly metadata: {
    read(): Promise<VaultMetadataStore | null>;
    saveBatch(
      snapshotId: number,
      batch: ReadonlyArray<{ resource: string; items: ReadonlyArray<VaultMetadataItem> }>,
    ): Promise<VaultMetadataStore>;
  };
  readonly session: {
    read(): Promise<VaultSessionRecord | null>;
    write(session: VaultSessionRecord): Promise<void>;
    clear(): Promise<void>;
  };
  readonly device: {
    read(): Promise<VaultDeviceRecord | null>;
    write(device: Omit<VaultDeviceRecord, 'updatedAt'>): Promise<VaultDeviceRecord>;
  };
}

async function hydrateFromVault(): Promise<VaultHydrationResult> {
  let queueRestored = 0;
  let queueSkipped = 0;
  try {
    const status = await getVaultStatus();
    if (status.linked) {
      const incoming = await readFromVaultFolder();
      const existing = await listAll();
      const res = await importVaultEntries(incoming, existing, enqueue);
      queueRestored = res.restored;
      queueSkipped = res.skipped;
    }
  } catch {
    // Vault folder may not have a queue file yet (fresh folder).
  }
  const [session, device, metadata] = await Promise.all([
    readSessionFromVault().catch(() => null),
    readDeviceFromVault().catch(() => null),
    readMetadataFromVault().catch(() => null),
  ]);
  return {
    queueRestored,
    queueSkipped,
    hasSession: session !== null,
    hasDevice: device !== null,
    hasMetadata: metadata !== null,
  };
}

export const derVault: DerVaultBrowserApi = {
  version: 1,
  status: getVaultStatus,
  async configure() {
    const existingEntries = await listAll().catch(() => [] as QueueEntry[]);
    const status = await linkVaultFolder(existingEntries);
    const hydrated = await hydrateFromVault();
    return { status: await getVaultStatus().catch(() => status), hydrated };
  },
  unlink: unlinkVaultFolder,
  hydrate: hydrateFromVault,
  get: vaultGet,
  set: vaultSet,
  delete: vaultDelete,
  keys: vaultListKeys,
  clearNamespace: vaultClearNamespace,
  subscribe: subscribeVaultChange,
  queue: {
    list: listAll,
    async exportFile() {
      const entries = await listAll();
      downloadVaultFile(entries);
      return entries.length;
    },
    async restoreFromFolder() {
      const incoming = await readFromVaultFolder();
      const existing = await listAll();
      return importVaultEntries(incoming, existing, enqueue);
    },
  },
  metadata: {
    read: readMetadataFromVault,
    saveBatch: saveMetadataBatchToVault,
  },
  session: {
    read: readSessionFromVault,
    write: saveSessionToVault,
    clear: clearSessionFromVault,
  },
  device: {
    read: readDeviceFromVault,
    write: saveDeviceToVault,
  },
};

declare global {
  interface Window {
    derVault?: DerVaultBrowserApi;
  }
}

/** Exposes `window.derVault` so browser scripts, dispatched apps, and
 *  field diagnostics have a single documented Vault API. */
export function installVaultBrowserApi(): DerVaultBrowserApi {
  if (typeof globalThis !== 'undefined') {
    (globalThis as unknown as { derVault?: DerVaultBrowserApi }).derVault = derVault;
  }
  return derVault;
}
