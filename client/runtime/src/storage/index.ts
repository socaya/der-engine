/**
 * DER Storage Module — Dedicated Client Storage Subsystem (DER-Only).
 *
 * Unifies every client-side storage mechanism under a single DER-branded
 * module and browser API (`window.derStorage` + `@der/app-sdk` `useStorage()`):
 *
 *   1. DER Storage Vault (`.dervault` / `.derwal`, container `DERV1:` / `DERW1:`,
 *      MIME `application/vnd.der.vault`, app stamp `DER-CLIENT`):
 *        - `der-offline-queue.dervault` & `der-offline.derwal` — queued captures & peer handoffs
 *        - `der-metadata.dervault` — DHIS2 metadata synced via DER Server or P2P
 *        - `der-session.dervault` — offline operator session continuity
 *        - `der-device.dervault` — enrolled device identity & approval state
 *        - `der-state.dervault` — namespaced key-value store for DER Client & dispatched apps
 *      Stored in the operator's linked OS Vault Folder (survives browser data wipes)
 *      with automatic OPFS mirroring.
 *
 *   2. Offline Capture Outbox (`offline/queue.ts` + `offline/replay.ts`):
 *      FIFO replay buffer for aggregate, event, tracker, and peer-handoff payloads.
 *
 *   3. Continuity & App Cache (`dbe/storage.ts`, `dbe/continuity.ts`, `sw.js`):
 *      Service Worker shell/app bundle cache and `/api/**` read-through mirror.
 *
 *   4. Browser & App SDK Surface (`window.derStorage` / `window.derVault`):
 *      Single typed API exclusively for DER Client screens and DER-dispatched apps.
 */
import { count as queueCount, listAll, type QueueEntry } from '../offline/queue';
import {
  ALL_VAULT_FILENAMES,
  VAULT_APP_ID,
  VAULT_APPS_FILENAME,
  VAULT_DEVICE_FILENAME,
  VAULT_MAGIC,
  VAULT_METADATA_FILENAME,
  VAULT_MIME,
  VAULT_QUEUE_FILENAME,
  VAULT_SESSION_FILENAME,
  VAULT_STATE_FILENAME,
  VAULT_WAL_FILENAME,
  WAL_MAGIC,
  type VaultStatus,
} from '../offline/vault';
import {
  derVault,
  installVaultBrowserApi,
  type DerVaultBrowserApi,
  type VaultHydrationResult,
} from '../offline/vaultApi';
import { collectContinuity, type ContinuitySnapshot } from '../dbe/continuity';
import { storageStatus, type StorageStatus } from '../dbe/storage';

export const DER_STORAGE_BRAND = 'DER Storage' as const;
export const DER_STORAGE_APP_ID = VAULT_APP_ID;
export const DER_STORAGE_MIME = VAULT_MIME;
export const DER_STORAGE_CONTAINER_MAGIC = VAULT_MAGIC;
export const DER_STORAGE_WAL_MAGIC = WAL_MAGIC;

export interface DerVaultFileDescriptor {
  readonly filename: string;
  readonly label: string;
  readonly purpose: string;
  readonly present: boolean;
}

export interface DerStorageReport {
  readonly brand: typeof DER_STORAGE_BRAND;
  readonly appId: typeof DER_STORAGE_APP_ID;
  readonly collectedAt: string;
  readonly vault: VaultStatus;
  readonly browser: StorageStatus;
  readonly continuity: ContinuitySnapshot;
  readonly outbox: {
    readonly total: number;
    readonly aggregate: number;
    readonly event: number;
    readonly tracker: number;
    readonly peerHandoff: number;
  };
  readonly metadata: {
    readonly snapshotId: number | null;
    readonly resourceCount: number;
    readonly itemCount: number;
    readonly updatedAt: string | null;
  };
  readonly files: readonly DerVaultFileDescriptor[];
}

const FILE_DESCRIPTORS: ReadonlyArray<{ filename: string; label: string; purpose: string }> = [
  {
    filename: VAULT_QUEUE_FILENAME,
    label: 'Offline capture outbox',
    purpose: 'Unsynced aggregate, event, tracker, and P2P workflow submissions',
  },
  {
    filename: VAULT_WAL_FILENAME,
    label: 'Write-ahead log (WAL)',
    purpose: 'Append-only crash-recovery journal for every offline capture',
  },
  {
    filename: VAULT_METADATA_FILENAME,
    label: 'DHIS2 metadata store',
    purpose: 'Programs, datasets, org units, and rules synced via server or P2P',
  },
  {
    filename: VAULT_APPS_FILENAME,
    label: 'Installed DER apps',
    purpose: 'Verified signed ESM app bundles cached for offline launch',
  },
  {
    filename: VAULT_SESSION_FILENAME,
    label: 'Operator session cache',
    purpose: 'Signed-in operator identity for cold offline reloads',
  },
  {
    filename: VAULT_DEVICE_FILENAME,
    label: 'Device identity',
    purpose: 'Enrolled DER device UUID and approval state',
  },
  {
    filename: VAULT_STATE_FILENAME,
    label: 'DER application state',
    purpose: 'Namespaced key-value store for DER Client & dispatched apps',
  },
];

export async function collectDerStorageReport(): Promise<DerStorageReport> {
  const [vault, browser, continuity, meta, agg, evt, trk, peer] = await Promise.all([
    derVault.status(),
    storageStatus(),
    collectContinuity(),
    derVault.metadata.read().catch(() => null),
    queueCount('aggregate').catch(() => 0),
    queueCount('event').catch(() => 0),
    queueCount('tracker').catch(() => 0),
    queueCount('peer-handoff').catch(() => 0),
  ]);

  const presentSet = new Set(vault.files);
  const files: DerVaultFileDescriptor[] = FILE_DESCRIPTORS.map((d) => ({
    ...d,
    present: presentSet.has(d.filename),
  }));

  let resourceCount = 0;
  let itemCount = 0;
  if (meta?.resources) {
    const entries = Object.values(meta.resources);
    resourceCount = entries.length;
    for (const list of entries) {
      itemCount += Array.isArray(list) ? list.length : 0;
    }
  }

  return {
    brand: DER_STORAGE_BRAND,
    appId: DER_STORAGE_APP_ID,
    collectedAt: new Date().toISOString(),
    vault,
    browser,
    continuity,
    outbox: {
      total: agg + evt + trk + peer,
      aggregate: agg,
      event: evt,
      tracker: trk,
      peerHandoff: peer,
    },
    metadata: {
      snapshotId: meta?.snapshotId ?? null,
      resourceCount,
      itemCount,
      updatedAt: meta?.updatedAt ?? null,
    },
    files,
  };
}

export interface DerStorageApi extends DerVaultBrowserApi {
  readonly brand: typeof DER_STORAGE_BRAND;
  readonly appId: typeof DER_STORAGE_APP_ID;
  readonly mimeType: typeof DER_STORAGE_MIME;
  readonly filenames: typeof ALL_VAULT_FILENAMES;
  report(): Promise<DerStorageReport>;
}

export const derStorage: DerStorageApi = {
  ...derVault,
  brand: DER_STORAGE_BRAND,
  appId: DER_STORAGE_APP_ID,
  mimeType: DER_STORAGE_MIME,
  filenames: ALL_VAULT_FILENAMES,
  report: collectDerStorageReport,
};

declare global {
  interface Window {
    derStorage?: DerStorageApi;
  }
}

/** Registers both `window.derStorage` (canonical DER Storage Module API)
 *  and `window.derVault` (Vault alias) for DER Client & dispatched apps. */
export function installDerStorageApi(): DerStorageApi {
  installVaultBrowserApi();
  if (typeof globalThis !== 'undefined') {
    (globalThis as unknown as { derStorage?: DerStorageApi }).derStorage = derStorage;
  }
  return derStorage;
}

export {
  ALL_VAULT_FILENAMES,
  derVault,
  listAll as listOutboxEntries,
  type DerVaultBrowserApi,
  type QueueEntry,
  type VaultHydrationResult,
  type VaultStatus,
};
