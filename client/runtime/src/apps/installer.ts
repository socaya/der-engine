import { type DBSchema, type IDBPDatabase, openDB } from 'idb';
import { fetchAppCatalogue, type CatalogueApp } from './catalogue';
import * as signatures from './signatures';
import { deviceApprovalMode } from '../api/edgeApi';
import { getStoredDeviceStatus } from '../device/DeviceEnrollment';
import {
  __setVaultHandleForTests,
  readAppBundleFromVault,
  readDeviceFromVault,
  readLatestAppBundleFromVault,
  readSessionFromVault,
  removeAppBundleFromVault,
  saveAppBundleToVault,
} from '../offline/vault';

const DB_NAME = 'der-apps';
const DB_VERSION = 1;

interface InstalledAppSchema extends DBSchema {
  installed: {
    key: string;              // `${appId}@${version}@${sha256}`
    value: {
      appId: string;
      appKey: string;
      version: string;
      bundleText: string;
      sha256: string;
      signatureB64: string;
      installedAt: string;
    };
  };
}

let dbPromise: Promise<IDBPDatabase<InstalledAppSchema>> | null = null;

function db(): Promise<IDBPDatabase<InstalledAppSchema>> {
  if (!dbPromise) {
    dbPromise = openDB<InstalledAppSchema>(DB_NAME, DB_VERSION, {
      upgrade(d) {
        if (!d.objectStoreNames.contains('installed')) {
          d.createObjectStore('installed');
        }
      },
    });
  }
  return dbPromise;
}

/** Test-only: close + delete the IDB + forget the handle. */
export async function __resetForTests(): Promise<void> {
  __setVaultHandleForTests(null);
  if (dbPromise) {
    try {
      const d = await dbPromise;
      d.close();
    } catch { /* ignore */ }
  }
  dbPromise = null;
  await new Promise<void>((resolve) => {
    const req = indexedDB.deleteDatabase(DB_NAME);
    req.onsuccess = () => resolve();
    req.onerror = () => resolve();
    req.onblocked = () => resolve();
  });
}

/**
 * Cache key is `${appId}@${version}@${sha256}`. Including the
 * sha256 makes it impossible for a stale cached bundle to shadow a
 * freshly uploaded one — admins frequently iterate on apps without
 * bumping the semver string (DER dev workflow + DHIS2 2.44 apps
 * both tolerate same-version re-uploads server-side via upsert).
 */
function key(appId: string, version: string, sha256: string): string {
  return `${appId}@${version}@${sha256}`;
}

export interface InstallError extends Error {
  readonly code:
    | 'FETCH_FAILED' | 'SHA256_MISMATCH' | 'SIGNATURE_INVALID'
    | 'SIGNING_KEY_UNAVAILABLE' | 'IDB_FAILED'
    | 'DEVICE_NOT_APPROVED';
}

function err(code: InstallError['code'], message: string): InstallError {
  const e = new Error(message) as InstallError & { code: InstallError['code'] };
  e.code = code;
  return e;
}

/** Decide whether a bundle may be returned from the installer. Returns
 *  true when the server is permissive, when the admin session is
 *  signed in (mirrors the server-side ADMIN bypass in
 *  DeviceApprovalInterceptor), when the stored device status is
 *  APPROVED, or when the mode probe cannot reach the server (true
 *  offline-first). Returns false only when the server was reached and
 *  reported strict mode AND the current session is not an admin AND
 *  the device isn't APPROVED. */
async function isEligibleToRunApps(): Promise<boolean> {
  let mode;
  try {
    mode = await deviceApprovalMode();
  } catch {
    return true;
  }
  if (!mode || mode.required === false) {
    return true;
  }
  if (await isAdminSession()) {
    return true;
  }
  const stored = getStoredDeviceStatus();
  if (stored === 'APPROVED') return true;
  const vaulted = await readDeviceFromVault().catch(() => null);
  return vaulted?.status === 'APPROVED';
}

/**
 * Probe {@code /edge-api/v1/auth/session} and return true when the
 * current session carries the ADMIN role. Mirrors the server-side
 * bypass in {@code DeviceApprovalInterceptor#isAuthenticatedAdmin()} —
 * admins operate from the admin UI and routinely need to inspect
 * installed apps on an un-enrolled device (NFR-05 audit still records
 * the serve via DER_APP_OPENED). When DER Server is offline, falls back
 * to the verified session persisted in DER Storage Vault.
 */
async function isAdminSession(): Promise<boolean> {
  try {
    const r = await fetch('/edge-api/v1/auth/session',
      { credentials: 'include', cache: 'no-store' });
    if (!r.ok) return false;
    const body = await r.json();
    const roles = (body?.roles ?? []) as string[];
    return Array.isArray(roles) && roles.includes('ADMIN');
  } catch {
    const cached = await readSessionFromVault().catch(() => null);
    return Array.isArray(cached?.roles) && cached.roles.includes('ADMIN');
  }
}

/**
 * Installer core: fetch the bundle for `app`, verify sha256 +
 * Ed25519 signature against DER's public key, then cache it in
 * IndexedDB keyed on `appId@version`. Idempotent — if the bundle
 * for this exact version is already cached, returns it without a
 * network hop (critical for offline-first).
 *
 * The in-browser cache lives in the `der-apps` IDB; the bundle
 * text is stored as a string so the AppHost can later wrap it in a
 * Blob + import() it as an ESM module. Bytes are kept out of
 * memory once the entry lands in IDB.
 */
export async function ensureInstalled(app: CatalogueApp): Promise<string> {
  // ADR-0019 slice B — if the server is in strict mode AND this
  // device isn't APPROVED, no bundle (cached or fresh) may run.
  // The probe fails open on network error so offline sessions that
  // were already approved continue to work from cache.
  if (!(await isEligibleToRunApps())) {
    throw err('DEVICE_NOT_APPROVED',
      'this device is not approved to run client apps');
  }
  const d = await db();
  const cached = await d.get('installed',
    key(app.appId, app.version, app.bundleSha256));
  if (cached) return cached.bundleText;

  // Vault fallback: if browser IDB was cleared (or fresh session with linked
  // OS Vault Folder), restore the verified bundle directly from der-apps.dervault
  // without needing DER Server online.
  const vaulted = await readAppBundleFromVault(app.appId, app.version, app.bundleSha256)
    .catch(() => null);
  if (vaulted) {
    try {
      await d.put('installed', vaulted, key(app.appId, app.version, app.bundleSha256));
    } catch { /* non-fatal */ }
    return vaulted.bundleText;
  }

  // Capture any pre-existing cached version for this app BEFORE
  // we evict it, so a SHA256_MISMATCH at fetch time can roll back
  // to it rather than leaving the operator staring at a "Could
  // not load" screen. The eviction loop below still runs so IDB
  // doesn't accumulate stale rows once a successful install
  // overwrites the fallback.
  let fallback: InstalledAppSchema['installed']['value'] | null = null;
  for (const k of (await d.getAllKeys('installed')) as string[]) {
    if (!k.startsWith(`${app.appId}@`)) continue;
    if (k.endsWith(`@${app.bundleSha256}`)) continue;
    if (!fallback) {
      const row = await d.get('installed', k);
      if (row) fallback = row;
    }
    await d.delete('installed', k);
  }

  let r: Response;
  try {
    const headers: Record<string, string> = {};
    let device: string | null = null;
    try { device = window.localStorage.getItem('der_device_id'); } catch { /* storage unavailable */ }
    if (device) headers['X-DER-Device-Id'] = device;
    r = await fetch(app.bundleUrl, {
      credentials: 'include',
      cache: 'no-store',
      headers,
    });
  } catch (fetchErr) {
    if (fallback) {
      console.warn('[installer] bundle fetch failed; falling back '
        + 'to previously installed version', fetchErr);
      await reinstateFallback(d, app, fallback);
      return fallback.bundleText;
    }
    const vaultFallback = await readLatestAppBundleFromVault(app.appId).catch(() => null);
    if (vaultFallback) {
      return vaultFallback.bundleText;
    }
    throw err('FETCH_FAILED', `bundle fetch failed: ${String(fetchErr)}`);
  }
  if (!r.ok) {
    // ADR-0019 slice B — don't fall back to cache on an authoritative
    // 403 from the approval interceptor. Cache shadow access is the
    // exact behaviour slice B was designed to prevent.
    if (r.status === 403) {
      throw err('DEVICE_NOT_APPROVED',
        'this device is not approved to run client apps');
    }
    if (fallback) {
      console.warn(`[installer] bundle fetch returned ${r.status}; `
        + 'falling back to previously installed version');
      await reinstateFallback(d, app, fallback);
      return fallback.bundleText;
    }
    throw err('FETCH_FAILED', `bundle fetch failed (${r.status})`);
  }
  const bundleBytes = new Uint8Array(await r.arrayBuffer());

  const sha = await signatures.sha256Hex(bundleBytes);
  let effectiveApp = app;
  if (sha !== app.bundleSha256) {
    // The catalogue hook may already be mounted when an administrator
    // replaces an app under the same version. Re-read the authoritative
    // row once before failing. The new bytes are accepted only when both
    // the refreshed hash below and its refreshed signature verify.
    const refreshed = (await fetchAppCatalogue())
      .find((candidate) => candidate.appId === app.appId);
    if (refreshed?.version === app.version
        && refreshed.bundleUrl === app.bundleUrl
        && refreshed.bundleSha256 === sha) {
      effectiveApp = refreshed;
    }
  }
  if (sha !== effectiveApp.bundleSha256) {
    // Catalogue is stale (admin just re-uploaded; the client
    // cached the previous catalogue row). Prefer a working old
    // bundle over a hard failure — the next catalogue refresh
    // will pick up the new bundleSha256 and ensureInstalled will
    // fetch cleanly.
    if (fallback) {
      console.warn(`[installer] sha256 mismatch for ${app.appKey}; `
        + `catalogue=${app.bundleSha256.slice(0, 12)}… `
        + `actual=${sha.slice(0, 12)}…; `
        + 'falling back to previously installed version');
      await reinstateFallback(d, app, fallback);
      return fallback.bundleText;
    }
    throw err('SHA256_MISMATCH',
      `bundle sha256 differs: catalogue=${app.bundleSha256} actual=${sha}`);
  }

  let publicKeyB64: string;
  try {
    publicKeyB64 = (await signatures.fetchSigningKey()).publicKeyB64;
  } catch {
    throw err('SIGNING_KEY_UNAVAILABLE', 'DER signing key is unavailable');
  }
  const ok = await signatures.verifyBundle(
    bundleBytes, effectiveApp.signatureB64, publicKeyB64);
  if (!ok) throw err('SIGNATURE_INVALID', 'bundle signature did not verify');

  const bundleText = new TextDecoder().decode(bundleBytes);
  const record = {
    appId: effectiveApp.appId,
    appKey: effectiveApp.appKey,
    version: effectiveApp.version,
    bundleText,
    sha256: sha,
    signatureB64: effectiveApp.signatureB64,
    installedAt: new Date().toISOString(),
  };
  try {
    await d.put('installed', record, key(effectiveApp.appId, effectiveApp.version,
      effectiveApp.bundleSha256));
  }
  /* v8 ignore start — IDB put only throws if the DB is being
   * upgraded concurrently or the browser kills the storage
   * partition mid-transaction; the surrounding runtime already
   * handles that at the shell level and we don't want the install
   * path to swallow the error silently. */
  catch (e) {
    throw err('IDB_FAILED', (e as Error).message);
  }
  /* v8 ignore stop */
  // Best-effort mirror to DER Storage Vault (der-apps.dervault) so verified
  // app bundles survive browser storage clears and launch when DER Server is OFF.
  void saveAppBundleToVault(record).catch(() => undefined);
  return bundleText;
}

/**
 * Re-insert a fallback row under its original key so subsequent
 * ensureInstalled calls (while the catalogue is still stale) can
 * hit the cached path and skip the eviction + fetch loop
 * entirely. The row is written back verbatim — we didn't touch
 * its sha256/signature, so it stays bit-identical to the version
 * the catalogue approved at install time.
 */
async function reinstateFallback(
  d: IDBPDatabase<InstalledAppSchema>,
  app: CatalogueApp,
  row: InstalledAppSchema['installed']['value'],
): Promise<void> {
  try {
    await d.put('installed', row, key(app.appId, row.version, row.sha256));
  } catch { /* IDB write failure is non-fatal — we still return the bytes. */ }
}

export async function listInstalled(): Promise<string[]> {
  const d = await db();
  return d.getAllKeys('installed') as Promise<string[]>;
}

export async function evictApp(appId: string, version?: string): Promise<void> {
  const d = await db();
  const keys = (await d.getAllKeys('installed')) as string[];
  const prefix = version ? `${appId}@${version}@` : `${appId}@`;
  for (const k of keys) {
    if (k.startsWith(prefix)) await d.delete('installed', k);
  }
  void removeAppBundleFromVault(appId, version).catch(() => undefined);
}

/**
 * Proactively fetches, verifies, and caches all `DER_ESM` apps in the
 * background while online so operators never hit an uncached app during
 * a DER Server outage. Best-effort; individual failures are skipped.
 */
export async function preinstallDerApps(
  apps: ReadonlyArray<CatalogueApp>,
): Promise<{ installed: number; failed: number }> {
  let installed = 0;
  let failed = 0;
  for (const app of apps) {
    if (app.hostKind !== 'DER_ESM') continue;
    try {
      await ensureInstalled(app);
      installed += 1;
    } catch {
      failed += 1;
    }
  }
  return { installed, failed };
}
