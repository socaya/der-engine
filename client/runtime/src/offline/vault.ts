/**
 * DER Client Offline Storage Vault (Option A).
 *
 * Mirrors unsynced offline captures and P2P handoffs outside the browser's
 * origin storage bucket so records survive a manual "Clear site data" wipe:
 *
 *   1. OS Folder Mirror (File System Access API on Chromium/Edge):
 *      Operator links a local OS folder (e.g. ~/DER-Offline/) once. Every
 *      enqueue/remove/clear automatically writes `der-offline-queue.json`
 *      directly to disk and appends new captures to `der-wal.ndjson`.
 *      Even if browser storage is completely wiped, re-linking that folder
 *      restores every unsynced record with deduplication.
 *
 *   2. Portable Vault Backup (all browsers — Chrome, Safari, Firefox):
 *      One-click Export (`der-offline-vault-*.json`) and Import/Restore
 *      with deterministic deduplication.
 */
import { openDB, type DBSchema, type IDBPDatabase } from 'idb';
import type { QueueEntry, QueueKind } from './queue';

export const VAULT_FORMAT = 'der-offline-vault';
export const VAULT_APP_ID = 'DER-CLIENT';
export const VAULT_VERSION = 1;
export const VAULT_MAGIC = 'DERV1:';
export const WAL_MAGIC = 'DERW1:';
export const VAULT_MIME = 'application/vnd.der.vault';
export const VAULT_QUEUE_FILENAME = 'der-offline-queue.dervault';
export const VAULT_WAL_FILENAME = 'der-offline.derwal';
export const VAULT_METADATA_FILENAME = 'der-metadata.dervault';
export const VAULT_SESSION_FILENAME = 'der-session.dervault';
export const VAULT_DEVICE_FILENAME = 'der-device.dervault';
export const VAULT_STATE_FILENAME = 'der-state.dervault';
export const VAULT_APPS_FILENAME = 'der-apps.dervault';

export const ALL_VAULT_FILENAMES = [
  VAULT_QUEUE_FILENAME,
  VAULT_WAL_FILENAME,
  VAULT_METADATA_FILENAME,
  VAULT_APPS_FILENAME,
  VAULT_SESSION_FILENAME,
  VAULT_DEVICE_FILENAME,
  VAULT_STATE_FILENAME,
] as const;

export interface VaultAppBundleRecord {
  readonly appId: string;
  readonly appKey: string;
  readonly version: string;
  readonly sha256: string;
  readonly signatureB64: string;
  readonly bundleText: string;
  readonly installedAt: string;
}

export interface VaultAppsStore {
  readonly format: 'der-apps-vault';
  readonly version: 1;
  readonly updatedAt: string;
  readonly bundles: Record<string, VaultAppBundleRecord>;
}

export interface VaultSessionRecord {
  readonly userId: string;
  readonly username: string;
  readonly displayName?: string;
  readonly roles: readonly string[];
  readonly expiresAt?: string;
}

export interface VaultDeviceRecord {
  readonly deviceId: string;
  readonly status?: string;
  readonly updatedAt: string;
}

export interface VaultStateStore {
  readonly format: 'der-state-vault';
  readonly version: 1;
  readonly updatedAt: string;
  readonly namespaces: Record<string, Record<string, unknown>>;
}

export interface VaultMetadataItem {
  readonly uid: string;
  readonly displayName: string;
  readonly payload: unknown;
}

export interface VaultMetadataStore {
  readonly format: 'der-metadata-vault';
  readonly version: 1;
  readonly snapshotId: number;
  readonly fingerprint: string;
  readonly updatedAt: string;
  readonly resources: Record<string, VaultMetadataItem[]>;
}

export interface VaultSnapshot {
  readonly app?: typeof VAULT_APP_ID;
  readonly format: typeof VAULT_FORMAT;
  readonly version: typeof VAULT_VERSION;
  readonly exportedAt: string;
  readonly count: number;
  readonly entries: ReadonlyArray<Omit<QueueEntry, 'id'>>;
}

export interface VaultStatus {
  readonly supported: boolean;
  readonly linked: boolean;
  readonly configured: boolean;
  readonly opfsAvailable: boolean;
  readonly storageTier: 'os-folder' | 'opfs' | 'memory';
  readonly folderName: string | null;
  readonly lastMirroredAt: string | null;
  readonly files: readonly string[];
}

interface DirHandleLike {
  readonly name: string;
  getFileHandle(name: string, options?: { create?: boolean }): Promise<FileHandleLike>;
  queryPermission?(opts?: { mode?: 'read' | 'readwrite' }): Promise<PermissionState>;
  requestPermission?(opts?: { mode?: 'read' | 'readwrite' }): Promise<PermissionState>;
}

interface FileHandleLike {
  getFile(): Promise<File>;
  createWritable(opts?: { keepExistingData?: boolean }): Promise<WritableLike>;
}

interface WritableLike {
  write(data: string | Blob | BufferSource | { type: 'write'; position?: number; data: string }): Promise<void>;
  close(): Promise<void>;
}

interface VaultHandleSchema extends DBSchema {
  handles: {
    key: string;
    value: { handle: DirHandleLike; linkedAt: string };
  };
}

const HANDLE_DB = 'der-vault-handles-v1';
const HANDLE_STORE = 'handles';
const HANDLE_KEY = 'primary-folder';

let handleDbPromise: Promise<IDBPDatabase<VaultHandleSchema>> | null = null;
let cachedDirHandle: DirHandleLike | null = null;
let lastMirroredAt: string | null = null;
let memoryMetadataVault: VaultMetadataStore | null = null;
let memorySessionVault: VaultSessionRecord | null = null;
let memoryDeviceVault: VaultDeviceRecord | null = null;
let memoryStateVault: VaultStateStore | null = null;
let memoryAppsVault: VaultAppsStore | null = null;
const vaultListeners = new Set<() => void>();

function notifyVaultChange(): void {
  for (const fn of vaultListeners) {
    try { fn(); } catch { /* ignore listener errors */ }
  }
}

export function subscribeVaultChange(listener: () => void): () => void {
  vaultListeners.add(listener);
  return () => { vaultListeners.delete(listener); };
}

export function isOpfsSupported(): boolean {
  return typeof navigator !== 'undefined'
    && typeof navigator.storage?.getDirectory === 'function';
}

async function getOpfsVaultDir(): Promise<DirHandleLike | null> {
  if (!isOpfsSupported()) return null;
  try {
    const root = await (navigator.storage as unknown as {
      getDirectory: () => Promise<{
        getDirectoryHandle: (name: string, opts?: { create?: boolean }) => Promise<DirHandleLike>;
      }>;
    }).getDirectory();
    return await root.getDirectoryHandle('der-vault', { create: true });
  } catch {
    return null;
  }
}

function handleDb(): Promise<IDBPDatabase<VaultHandleSchema>> {
  if (!handleDbPromise) {
    handleDbPromise = openDB<VaultHandleSchema>(HANDLE_DB, 1, {
      upgrade(db) {
        if (!db.objectStoreNames.contains(HANDLE_STORE)) {
          db.createObjectStore(HANDLE_STORE);
        }
      },
    });
  }
  return handleDbPromise;
}

export function isFolderVaultSupported(): boolean {
  return typeof (globalThis as { showDirectoryPicker?: unknown }).showDirectoryPicker === 'function';
}

export function entryFingerprint(e: Pick<QueueEntry, 'kind' | 'url' | 'method' | 'createdAt' | 'body'>): string {
  return `${e.kind}|${e.method}|${e.url}|${e.createdAt}|${JSON.stringify(e.body ?? null)}`;
}

export function serializeVault(entries: ReadonlyArray<QueueEntry | Omit<QueueEntry, 'id'>>): VaultSnapshot {
  const clean = entries.map((e) => ({
    kind: e.kind,
    url: e.url,
    method: e.method,
    body: e.body,
    ...(e.headers ? { headers: e.headers } : {}),
    ...(e.sourceDevice ? { sourceDevice: e.sourceDevice } : {}),
    createdAt: e.createdAt,
    attempts: e.attempts ?? 0,
    ...(e.lastError ? { lastError: e.lastError } : {}),
  }));
  return {
    app: VAULT_APP_ID,
    format: VAULT_FORMAT,
    version: VAULT_VERSION,
    exportedAt: new Date().toISOString(),
    count: clean.length,
    entries: clean,
  };
}

const VALID_KINDS = new Set<QueueKind>(['aggregate', 'event', 'tracker', 'peer-handoff']);

/** Fast deterministic FNV-1a 64-bit-ish hex checksum for tamper/corruption detection. */
function checksumHex(input: string): string {
  let h1 = 0x811c9dc5;
  let h2 = 0x01000193;
  for (let i = 0; i < input.length; i += 1) {
    const c = input.charCodeAt(i);
    h1 = Math.imul(h1 ^ c, 0x01000193) >>> 0;
    h2 = Math.imul(h2 ^ (c + i), 0x85ebca6b) >>> 0;
  }
  return h1.toString(16).padStart(8, '0') + h2.toString(16).padStart(8, '0');
}

function toBase64Url(text: string): string {
  const bytes = new TextEncoder().encode(text);
  let bin = '';
  for (let i = 0; i < bytes.length; i += 1) bin += String.fromCharCode(bytes[i]);
  return btoa(bin).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

function fromBase64Url(b64u: string): string {
  const b64 = b64u.replace(/-/g, '+').replace(/_/g, '/');
  const padded = b64 + '='.repeat((4 - (b64.length % 4)) % 4);
  const bin = atob(padded);
  const bytes = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i += 1) bytes[i] = bin.charCodeAt(i);
  return new TextDecoder().decode(bytes);
}

/** Encodes a vault snapshot into the DER-specific `.dervault` container
 *  (`DERV1:<checksum>:<base64url>`). */
export function encodeDerVault(entries: ReadonlyArray<QueueEntry | Omit<QueueEntry, 'id'>>): string {
  const json = JSON.stringify(serializeVault(entries));
  const payload = toBase64Url(json);
  const sum = checksumHex(payload);
  return `${VAULT_MAGIC}${sum}:${payload}`;
}

export function parseVaultJson(raw: string): Array<Omit<QueueEntry, 'id'>> {
  const trimmed = raw.trim();
  if (!trimmed) throw new Error('Vault file is empty');
  let jsonText = trimmed;
  if (trimmed.startsWith(VAULT_MAGIC)) {
    const rest = trimmed.slice(VAULT_MAGIC.length);
    const sep = rest.indexOf(':');
    if (sep <= 0) throw new Error('Invalid .dervault header');
    const sum = rest.slice(0, sep);
    const payload = rest.slice(sep + 1);
    if (checksumHex(payload) !== sum) {
      throw new Error('DER vault checksum mismatch — file may be corrupted or tampered');
    }
    try {
      jsonText = fromBase64Url(payload);
    } catch {
      throw new Error('Corrupted .dervault payload');
    }
  }
  let parsed: Partial<VaultSnapshot>;
  try {
    parsed = JSON.parse(jsonText) as Partial<VaultSnapshot>;
  } catch {
    throw new Error('Vault file is not valid JSON');
  }
  if (
    parsed.format !== VAULT_FORMAT
    || parsed.version !== VAULT_VERSION
    || (parsed.app !== undefined && parsed.app !== VAULT_APP_ID)
    || !Array.isArray(parsed.entries)
  ) {
    throw new Error('Unsupported DER offline vault format');
  }
  const out: Array<Omit<QueueEntry, 'id'>> = [];
  for (const item of parsed.entries) {
    if (!item || typeof item !== 'object') continue;
    const kind = item.kind as QueueKind;
    if (!VALID_KINDS.has(kind) || typeof item.url !== 'string' || !item.url) continue;
    out.push({
      kind,
      url: item.url,
      method: item.method === 'PUT' ? 'PUT' : 'POST',
      body: item.body,
      ...(item.headers ? { headers: item.headers } : {}),
      ...(item.sourceDevice ? { sourceDevice: item.sourceDevice } : {}),
      createdAt: typeof item.createdAt === 'string' ? item.createdAt : new Date().toISOString(),
      attempts: typeof item.attempts === 'number' ? item.attempts : 0,
      ...(typeof item.lastError === 'string' ? { lastError: item.lastError } : {}),
    });
  }
  return out;
}

/** Deduplicates imported entries against the existing IndexedDB queue and
 *  inserts only missing records via the supplied enqueue callback. */
export async function importVaultEntries(
  incoming: ReadonlyArray<Omit<QueueEntry, 'id'>>,
  existing: ReadonlyArray<QueueEntry>,
  enqueueFn: (entry: {
    kind: QueueKind;
    url: string;
    method?: 'POST' | 'PUT';
    body: unknown;
    headers?: Record<string, string>;
    sourceDevice?: string;
    createdAt?: string;
  }) => Promise<number>,
): Promise<{ restored: number; skipped: number }> {
  const seen = new Set(existing.map((e) => entryFingerprint(e)));
  let restored = 0;
  let skipped = 0;
  for (const item of incoming) {
    const fp = entryFingerprint(item);
    if (seen.has(fp)) {
      skipped += 1;
      continue;
    }
    await enqueueFn({
      kind: item.kind,
      url: item.url,
      method: item.method,
      body: item.body,
      headers: item.headers,
      sourceDevice: item.sourceDevice,
      createdAt: item.createdAt,
    });
    seen.add(fp);
    restored += 1;
  }
  return { restored, skipped };
}

/** Downloads the current offline queue as a DER-specific `.dervault` file. */
export function downloadVaultFile(entries: ReadonlyArray<QueueEntry>): void {
  const encoded = encodeDerVault(entries);
  const blob = new Blob([encoded], { type: VAULT_MIME });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  const stamp = new Date().toISOString().replace(/[:.]/g, '-').slice(0, 19);
  a.href = url;
  a.download = `der-offline-vault-${stamp}.dervault`;
  document.body.appendChild(a);
  a.click();
  document.body.removeChild(a);
  URL.revokeObjectURL(url);
}

async function loadStoredHandle(): Promise<DirHandleLike | null> {
  if (cachedDirHandle) return cachedDirHandle;
  try {
    const db = await handleDb();
    const rec = await db.get(HANDLE_STORE, HANDLE_KEY);
    if (rec?.handle) {
      cachedDirHandle = rec.handle;
      return cachedDirHandle;
    }
  } catch {
    // IDB unavailable (e.g. private mode or tests).
  }
  return null;
}

export async function listVaultFiles(): Promise<string[]> {
  const present: string[] = [];
  const handle = (await loadStoredHandle()) ?? (await getOpfsVaultDir());
  if (!handle) {
    if (memoryMetadataVault) present.push(VAULT_METADATA_FILENAME);
    if (memoryAppsVault && Object.keys(memoryAppsVault.bundles).length > 0) {
      present.push(VAULT_APPS_FILENAME);
    }
    if (memorySessionVault) present.push(VAULT_SESSION_FILENAME);
    if (memoryDeviceVault) present.push(VAULT_DEVICE_FILENAME);
    if (memoryStateVault) present.push(VAULT_STATE_FILENAME);
    return present;
  }
  try {
    if (handle.queryPermission) {
      const perm = await handle.queryPermission({ mode: 'read' });
      if (perm !== 'granted') return present;
    }
    for (const name of ALL_VAULT_FILENAMES) {
      try {
        await handle.getFileHandle(name);
        present.push(name);
      } catch {
        // File does not exist yet.
      }
    }
  } catch {
    // Ignore permission errors.
  }
  return present;
}

export async function getVaultStatus(): Promise<VaultStatus> {
  const handle = await loadStoredHandle();
  const opfsAvailable = isOpfsSupported();
  const linked = handle !== null;
  const files = await listVaultFiles();
  return {
    supported: isFolderVaultSupported(),
    linked,
    configured: linked || opfsAvailable,
    opfsAvailable,
    storageTier: linked ? 'os-folder' : opfsAvailable ? 'opfs' : 'memory',
    folderName: handle?.name ?? null,
    lastMirroredAt,
    files,
  };
}

/** Prompts the user to pick a local OS folder (e.g. ~/DER-Offline/) and
 *  immediately mirrors the current queue snapshot into it. */
export async function linkVaultFolder(
  currentEntries: ReadonlyArray<QueueEntry>,
): Promise<VaultStatus> {
  const picker = (globalThis as {
    showDirectoryPicker?: (opts?: { mode?: string }) => Promise<DirHandleLike>;
  }).showDirectoryPicker;
  if (!picker) {
    throw new Error('OS folder vault requires Chrome, Edge, or another Chromium browser');
  }
  const handle = await picker({ mode: 'readwrite' });
  cachedDirHandle = handle;
  try {
    const db = await handleDb();
    await db.put(HANDLE_STORE, { handle, linkedAt: new Date().toISOString() }, HANDLE_KEY);
  } catch {
    // Non-fatal; handle still lives in memory for this session.
  }
  await mirrorQueueToVault(currentEntries);
  notifyVaultChange();
  return getVaultStatus();
}

export async function unlinkVaultFolder(): Promise<void> {
  cachedDirHandle = null;
  try {
    const db = await handleDb();
    await db.delete(HANDLE_STORE, HANDLE_KEY);
  } catch {
    // Ignore.
  }
  notifyVaultChange();
}

/** Best-effort mirror of the live queue snapshot to the linked OS folder AND
 *  browser OPFS vault (Proposal §3.3 — survives browser wipes across Chromium,
 *  Firefox, and Safari). Never throws — IndexedDB remains primary. */
export async function mirrorQueueToVault(
  entries: ReadonlyArray<QueueEntry>,
  appendedEntry?: Omit<QueueEntry, 'id'>,
): Promise<boolean> {
  const encodedQueue = encodeDerVault(entries);
  const walLine = appendedEntry
    ? (() => {
      const rawLine = JSON.stringify({ op: 'ENQUEUE', at: new Date().toISOString(), entry: appendedEntry });
      const walPayload = toBase64Url(rawLine);
      return `${WAL_MAGIC}${checksumHex(walPayload)}:${walPayload}\n`;
    })()
    : null;

  let wroteAny = false;
  const targets: DirHandleLike[] = [];
  const osHandle = await loadStoredHandle();
  if (osHandle) {
    try {
      const perm = osHandle.queryPermission
        ? await osHandle.queryPermission({ mode: 'readwrite' })
        : 'granted';
      if (perm === 'granted') targets.push(osHandle);
    } catch { /* ignore */ }
  }
  const opfsDir = await getOpfsVaultDir();
  if (opfsDir) targets.push(opfsDir);

  for (const dir of targets) {
    try {
      const fh = await dir.getFileHandle(VAULT_QUEUE_FILENAME, { create: true });
      const w = await fh.createWritable();
      await w.write(encodedQueue);
      await w.close();
      if (walLine) {
        const walFh = await dir.getFileHandle(VAULT_WAL_FILENAME, { create: true });
        const existingFile = await walFh.getFile();
        const walW = await walFh.createWritable({ keepExistingData: true });
        await walW.write({ type: 'write', position: existingFile.size, data: walLine });
        await walW.close();
      }
      wroteAny = true;
    } catch { /* try next tier */ }
  }
  if (wroteAny) {
    lastMirroredAt = new Date().toISOString();
  }
  return wroteAny;
}

/** Reads `der-offline-queue.json` from the linked OS folder (or prompts the
 *  user to pick their existing vault folder if browser storage was wiped). */
export async function readFromVaultFolder(): Promise<Array<Omit<QueueEntry, 'id'>>> {
  let handle = await loadStoredHandle();
  if (!handle) {
    const picker = (globalThis as {
      showDirectoryPicker?: (opts?: { mode?: string }) => Promise<DirHandleLike>;
    }).showDirectoryPicker;
    if (!picker) {
      throw new Error('OS folder vault is not supported in this browser — use Import backup file instead');
    }
    handle = await picker({ mode: 'readwrite' });
    cachedDirHandle = handle;
    try {
      const db = await handleDb();
      await db.put(HANDLE_STORE, { handle, linkedAt: new Date().toISOString() }, HANDLE_KEY);
    } catch { /* ignore */ }
  } else if (handle.requestPermission) {
    const perm = await handle.requestPermission({ mode: 'readwrite' });
    if (perm !== 'granted') {
      throw new Error('Folder read permission was not granted');
    }
  }
  const fh = await handle.getFileHandle(VAULT_QUEUE_FILENAME);
  const file = await fh.getFile();
  const text = await file.text();
  return parseVaultJson(text);
}

/** Reads the DER Vault metadata store (`der-metadata.dervault`) from the
 *  linked OS folder, falling back to the in-memory vault cache. */
export async function readMetadataFromVault(): Promise<VaultMetadataStore | null> {
  const handle = await loadStoredHandle();
  if (handle) {
    try {
      if (handle.queryPermission) {
        const perm = await handle.queryPermission({ mode: 'read' });
        if (perm !== 'granted') return memoryMetadataVault;
      }
      const fh = await handle.getFileHandle(VAULT_METADATA_FILENAME);
      const file = await fh.getFile();
      const raw = (await file.text()).trim();
      if (raw.startsWith(VAULT_MAGIC)) {
        const rest = raw.slice(VAULT_MAGIC.length);
        const sep = rest.indexOf(':');
        if (sep > 0) {
          const sum = rest.slice(0, sep);
          const payload = rest.slice(sep + 1);
          if (checksumHex(payload) === sum) {
            const parsed = JSON.parse(fromBase64Url(payload)) as VaultMetadataStore;
            if (parsed.format === 'der-metadata-vault' && parsed.version === 1) {
              memoryMetadataVault = parsed;
              return parsed;
            }
          }
        }
      }
    } catch {
      // File not yet created or permission not granted; fall back to memory cache.
    }
  }
  return memoryMetadataVault;
}

/** Merges a P2P or server metadata batch into the DER Vault (`der-metadata.dervault`)
 *  so offline clients can serve and re-share DHIS2 metadata without DER Server. */
export async function saveMetadataBatchToVault(
  snapshotId: number,
  batch: ReadonlyArray<{ resource: string; items: ReadonlyArray<VaultMetadataItem> }>,
): Promise<VaultMetadataStore> {
  const current = (await readMetadataFromVault()) ?? {
    format: 'der-metadata-vault' as const,
    version: 1 as const,
    snapshotId,
    fingerprint: `vault-${snapshotId}`,
    updatedAt: new Date().toISOString(),
    resources: {},
  };
  const nextResources: Record<string, VaultMetadataItem[]> = { ...current.resources };
  for (const chunk of batch) {
    if (!chunk?.resource || !Array.isArray(chunk.items)) continue;
    const byUid = new Map<string, VaultMetadataItem>();
    for (const prev of nextResources[chunk.resource] ?? []) {
      byUid.set(prev.uid, prev);
    }
    for (const item of chunk.items) {
      if (item && typeof item.uid === 'string') {
        byUid.set(item.uid, item);
      }
    }
    nextResources[chunk.resource] = Array.from(byUid.values());
  }
  const encodedResources = JSON.stringify(nextResources);
  const updated: VaultMetadataStore = {
    format: 'der-metadata-vault',
    version: 1,
    snapshotId: snapshotId || current.snapshotId,
    fingerprint: `vault-${snapshotId}-${checksumHex(encodedResources)}`,
    updatedAt: new Date().toISOString(),
    resources: nextResources,
  };
  memoryMetadataVault = updated;

  const handle = await loadStoredHandle();
  if (handle) {
    try {
      if (handle.queryPermission) {
        const perm = await handle.queryPermission({ mode: 'readwrite' });
        if (perm !== 'granted') return updated;
      }
      const fh = await handle.getFileHandle(VAULT_METADATA_FILENAME, { create: true });
      const w = await fh.createWritable();
      const payload = toBase64Url(JSON.stringify(updated));
      await w.write(`${VAULT_MAGIC}${checksumHex(payload)}:${payload}`);
      await w.close();
    } catch {
      // Non-fatal: in-memory vault still holds the merged metadata.
    }
  }
  return updated;
}

/** Generic checksummed container helpers for all DER-only `.dervault` files. */
export function encodeDerContainer(data: unknown): string {
  const envelope = (data && typeof data === 'object' && !Array.isArray(data))
    ? { app: VAULT_APP_ID, ...(data as Record<string, unknown>) }
    : data;
  const payload = toBase64Url(JSON.stringify(envelope));
  return `${VAULT_MAGIC}${checksumHex(payload)}:${payload}`;
}

export function decodeDerContainer<T>(raw: string): T | null {
  const trimmed = raw.trim();
  if (!trimmed.startsWith(VAULT_MAGIC)) return null;
  const rest = trimmed.slice(VAULT_MAGIC.length);
  const sep = rest.indexOf(':');
  if (sep <= 0) return null;
  const sum = rest.slice(0, sep);
  const payload = rest.slice(sep + 1);
  if (checksumHex(payload) !== sum) return null;
  try {
    const parsed = JSON.parse(fromBase64Url(payload)) as Record<string, unknown>;
    if (parsed && typeof parsed === 'object' && 'app' in parsed && parsed.app !== VAULT_APP_ID) {
      return null;
    }
    return parsed as T;
  } catch {
    return null;
  }
}

async function writeVaultFile(filename: string, encoded: string): Promise<boolean> {
  let wrote = false;
  const osHandle = await loadStoredHandle();
  if (osHandle) {
    try {
      let permitted = true;
      if (osHandle.queryPermission) {
        permitted = (await osHandle.queryPermission({ mode: 'readwrite' })) === 'granted';
      }
      if (permitted) {
        const fh = await osHandle.getFileHandle(filename, { create: true });
        const w = await fh.createWritable();
        await w.write(encoded);
        await w.close();
        lastMirroredAt = new Date().toISOString();
        wrote = true;
      }
    } catch {
      // Non-fatal; continue to OPFS mirror.
    }
  }
  const opfsDir = await getOpfsVaultDir();
  if (opfsDir) {
    try {
      const fh = await opfsDir.getFileHandle(filename, { create: true });
      const w = await fh.createWritable();
      await w.write(encoded);
      await w.close();
      if (!wrote) lastMirroredAt = new Date().toISOString();
      wrote = true;
    } catch {
      // OPFS write unavailable.
    }
  }
  if (wrote) notifyVaultChange();
  return wrote;
}

async function readVaultFile(filename: string): Promise<string | null> {
  const osHandle = await loadStoredHandle();
  if (osHandle) {
    try {
      let permitted = true;
      if (osHandle.queryPermission) {
        permitted = (await osHandle.queryPermission({ mode: 'read' })) === 'granted';
      }
      if (permitted) {
        const fh = await osHandle.getFileHandle(filename);
        const file = await fh.getFile();
        return await file.text();
      }
    } catch {
      // File may not exist in OS folder yet; check OPFS.
    }
  }
  const opfsDir = await getOpfsVaultDir();
  if (opfsDir) {
    try {
      const fh = await opfsDir.getFileHandle(filename);
      const file = await fh.getFile();
      return await file.text();
    } catch {
      // Not in OPFS either.
    }
  }
  return null;
}

/** Session Vault (`der-session.dervault`) */
export async function saveSessionToVault(session: VaultSessionRecord): Promise<void> {
  memorySessionVault = session;
  await writeVaultFile(VAULT_SESSION_FILENAME, encodeDerContainer({
    format: 'der-session-vault',
    version: 1,
    updatedAt: new Date().toISOString(),
    session,
  }));
}

export async function readSessionFromVault(): Promise<VaultSessionRecord | null> {
  const raw = await readVaultFile(VAULT_SESSION_FILENAME);
  if (raw) {
    const parsed = decodeDerContainer<{
      format?: string;
      version?: number;
      session?: VaultSessionRecord | null;
    }>(raw);
    if (parsed?.format === 'der-session-vault' && parsed.version === 1) {
      const s = parsed.session ?? null;
      if (s?.expiresAt) {
        const exp = Date.parse(s.expiresAt);
        if (Number.isFinite(exp) && exp < Date.now()) {
          memorySessionVault = null;
          return null;
        }
      }
      memorySessionVault = s;
      return s;
    }
  }
  return memorySessionVault;
}

export async function clearSessionFromVault(): Promise<void> {
  memorySessionVault = null;
  await writeVaultFile(VAULT_SESSION_FILENAME, encodeDerContainer({
    format: 'der-session-vault',
    version: 1,
    updatedAt: new Date().toISOString(),
    session: null,
  }));
}

/** Device Identity Vault (`der-device.dervault`) */
export async function saveDeviceToVault(device: Omit<VaultDeviceRecord, 'updatedAt'>): Promise<VaultDeviceRecord> {
  const rec: VaultDeviceRecord = {
    deviceId: device.deviceId,
    ...(device.status ? { status: device.status } : {}),
    updatedAt: new Date().toISOString(),
  };
  memoryDeviceVault = rec;
  await writeVaultFile(VAULT_DEVICE_FILENAME, encodeDerContainer({
    format: 'der-device-vault',
    version: 1,
    device: rec,
  }));
  return rec;
}

export async function readDeviceFromVault(): Promise<VaultDeviceRecord | null> {
  const raw = await readVaultFile(VAULT_DEVICE_FILENAME);
  if (raw) {
    const parsed = decodeDerContainer<{
      format?: string;
      version?: number;
      device?: VaultDeviceRecord;
    }>(raw);
    if (parsed?.format === 'der-device-vault' && parsed.version === 1 && parsed.device?.deviceId) {
      memoryDeviceVault = parsed.device;
      return parsed.device;
    }
  }
  return memoryDeviceVault;
}

/** General Key-Value State Vault (`der-state.dervault`) for DER Client & dispatched apps */
async function loadStateStore(): Promise<VaultStateStore> {
  const raw = await readVaultFile(VAULT_STATE_FILENAME);
  if (raw) {
    const parsed = decodeDerContainer<VaultStateStore>(raw);
    if (parsed?.format === 'der-state-vault' && parsed.version === 1 && parsed.namespaces) {
      memoryStateVault = parsed;
      return parsed;
    }
  }
  if (memoryStateVault) return memoryStateVault;
  const empty: VaultStateStore = {
    format: 'der-state-vault',
    version: 1,
    updatedAt: new Date().toISOString(),
    namespaces: {},
  };
  memoryStateVault = empty;
  return empty;
}

async function persistStateStore(store: VaultStateStore): Promise<void> {
  memoryStateVault = store;
  await writeVaultFile(VAULT_STATE_FILENAME, encodeDerContainer(store));
}

export async function vaultGet<T = unknown>(namespace: string, key: string): Promise<T | null> {
  const store = await loadStateStore();
  const ns = store.namespaces[namespace];
  if (!ns || !(key in ns)) return null;
  return ns[key] as T;
}

export async function vaultSet(namespace: string, key: string, value: unknown): Promise<void> {
  const store = await loadStateStore();
  const next: VaultStateStore = {
    format: 'der-state-vault',
    version: 1,
    updatedAt: new Date().toISOString(),
    namespaces: {
      ...store.namespaces,
      [namespace]: {
        ...(store.namespaces[namespace] ?? {}),
        [key]: value,
      },
    },
  };
  await persistStateStore(next);
}

export async function vaultDelete(namespace: string, key: string): Promise<void> {
  const store = await loadStateStore();
  const existing = store.namespaces[namespace];
  if (!existing || !(key in existing)) return;
  const { [key]: _removed, ...rest } = existing;
  const next: VaultStateStore = {
    format: 'der-state-vault',
    version: 1,
    updatedAt: new Date().toISOString(),
    namespaces: {
      ...store.namespaces,
      [namespace]: rest,
    },
  };
  await persistStateStore(next);
}

export async function vaultListKeys(namespace: string): Promise<string[]> {
  const store = await loadStateStore();
  const ns = store.namespaces[namespace];
  return ns ? Object.keys(ns) : [];
}

export async function vaultClearNamespace(namespace: string): Promise<void> {
  const store = await loadStateStore();
  if (!(namespace in store.namespaces)) return;
  const { [namespace]: _removed, ...rest } = store.namespaces;
  await persistStateStore({
    format: 'der-state-vault',
    version: 1,
    updatedAt: new Date().toISOString(),
    namespaces: rest,
  });
}

/** Installed DER Apps Vault (`der-apps.dervault`) */
async function loadAppsStore(): Promise<VaultAppsStore> {
  const raw = await readVaultFile(VAULT_APPS_FILENAME);
  if (raw) {
    const parsed = decodeDerContainer<VaultAppsStore>(raw);
    if (parsed?.format === 'der-apps-vault' && parsed.version === 1 && parsed.bundles) {
      memoryAppsVault = parsed;
      return parsed;
    }
  }
  if (memoryAppsVault) return memoryAppsVault;
  const empty: VaultAppsStore = {
    format: 'der-apps-vault',
    version: 1,
    updatedAt: new Date().toISOString(),
    bundles: {},
  };
  memoryAppsVault = empty;
  return empty;
}

async function persistAppsStore(store: VaultAppsStore): Promise<void> {
  memoryAppsVault = store;
  await writeVaultFile(VAULT_APPS_FILENAME, encodeDerContainer(store));
}

export async function saveAppBundleToVault(record: VaultAppBundleRecord): Promise<void> {
  const store = await loadAppsStore();
  const cacheKey = `${record.appId}@${record.version}@${record.sha256}`;
  const nextBundles: Record<string, VaultAppBundleRecord> = {};
  for (const [k, v] of Object.entries(store.bundles)) {
    if (!k.startsWith(`${record.appId}@`) || k === cacheKey) {
      nextBundles[k] = v;
    }
  }
  nextBundles[cacheKey] = record;
  await persistAppsStore({
    format: 'der-apps-vault',
    version: 1,
    updatedAt: new Date().toISOString(),
    bundles: nextBundles,
  });
}

export async function readAppBundleFromVault(
  appId: string,
  version: string,
  sha256: string,
): Promise<VaultAppBundleRecord | null> {
  const store = await loadAppsStore();
  return store.bundles[`${appId}@${version}@${sha256}`] ?? null;
}

export async function readLatestAppBundleFromVault(
  appId: string,
): Promise<VaultAppBundleRecord | null> {
  const store = await loadAppsStore();
  for (const [k, rec] of Object.entries(store.bundles)) {
    if (k.startsWith(`${appId}@`)) return rec;
  }
  return null;
}

export async function removeAppBundleFromVault(appId: string, version?: string): Promise<void> {
  const store = await loadAppsStore();
  const prefix = version ? `${appId}@${version}@` : `${appId}@`;
  const nextBundles: Record<string, VaultAppBundleRecord> = {};
  let changed = false;
  for (const [k, v] of Object.entries(store.bundles)) {
    if (k.startsWith(prefix)) {
      changed = true;
    } else {
      nextBundles[k] = v;
    }
  }
  if (!changed) return;
  await persistAppsStore({
    format: 'der-apps-vault',
    version: 1,
    updatedAt: new Date().toISOString(),
    bundles: nextBundles,
  });
}

export async function listVaultAppKeys(): Promise<string[]> {
  const store = await loadAppsStore();
  return Object.keys(store.bundles);
}

/** Test-only helper to inject a mock directory handle. */
export function __setVaultHandleForTests(handle: DirHandleLike | null): void {
  cachedDirHandle = handle;
  lastMirroredAt = null;
  memoryMetadataVault = null;
  memorySessionVault = null;
  memoryDeviceVault = null;
  memoryStateVault = null;
  memoryAppsVault = null;
}
