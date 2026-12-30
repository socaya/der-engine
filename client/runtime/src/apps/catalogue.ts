import { useEffect, useState } from 'react';
import { vaultGet, vaultSet } from '../offline/vault';

/** DER-APPS-DHIS2-001 FR-APP-001 — which host mounts this app. */
export type HostKind = 'DER_ESM' | 'DHIS2_IFRAME';

/** Provenance (D1). */
export type AppSource = 'DER_BUILTIN' | 'MANUAL_UPLOAD' | 'CENTRAL_SYNC';

/** Signing posture (D2). */
export type TrustLevel = 'SIGNED' | 'UNSIGNED';

/** Phase 5d — how the client should actually mount a DHIS2_IFRAME app.
 *  Default is `'DEEPLINK'` (open /dhis-web-<key>/ in a new tab, which
 *  matches the Phase 03 pattern for DHIS2-adjacent apps); `'IFRAME'`
 *  keeps the Phase 2b in-shell sandbox mount for admins who want it. */
export type LaunchMode = 'DEEPLINK' | 'IFRAME';

export interface CatalogueApp {
  readonly appId: string;
  readonly appKey: string;
  readonly displayName: string;
  readonly module: string | null;
  readonly version: string;
  readonly bundleUrl: string;
  readonly bundleSha256: string;
  readonly signatureB64: string;
  readonly requiresDerApi: string;
  /** From C-UI-5c zip packaging: `/edge-api/v1/apps/<id>/<v>/icon`
   *  when the app shipped an icon in its manifest, else `null`. */
  readonly iconUrl: string | null;
  /** Phase 2 hybrid dispatcher — picks which client-side host mounts
   *  the app. Defaults to DER_ESM when the server response lacks the
   *  field (for forward-compat with pre-Phase-2a servers). */
  readonly hostKind: HostKind;
  /** Where the app bundle came from. */
  readonly source: AppSource;
  /** Whether the server verified an Ed25519 signature on this bundle. */
  readonly trustLevel: TrustLevel;
  /** DHIS2_IFRAME only — the URL the iframe loads as its src. Null for
   *  DER_ESM apps, which use `bundleUrl` via dynamic import. */
  readonly launchUrl: string | null;
  /** DHIS2_IFRAME only — `'DEEPLINK'` (new-tab default) or `'IFRAME'`
   *  (in-shell sandbox). Null for DER_ESM apps. */
  readonly launchMode: LaunchMode | null;
  /** True when the app depends on a cross-origin-isolated context
   *  (OPFS synchronous access, SharedArrayBuffer, Atomics). Detected
   *  server-side by the presence of coi-serviceworker.js in the app
   *  bundle. The dispatcher opens such apps via a top-level
   *  navigation to /dhis-web-&lt;key&gt;/ instead of iframe-wrapping
   *  — an iframe parent without COOP/COEP makes the child
   *  non-isolated regardless of the response headers.
   *  Optional for backward-compat with older server responses that
   *  don't emit the field; absent treated as false. */
  readonly needsCrossOriginIsolation?: boolean;
}

export interface CatalogueResult {
  readonly apps: readonly CatalogueApp[];
  readonly loading: boolean;
}

function sanitize(raw: unknown): CatalogueApp[] {
  if (raw == null || typeof raw !== 'object') return [];
  const list = (raw as { apps?: unknown }).apps;
  if (!Array.isArray(list)) return [];
  return list.flatMap((r): CatalogueApp[] => {
    if (!r || typeof r !== 'object') return [];
    const o = r as Record<string, unknown>;
    if (typeof o.appId !== 'string'
      || typeof o.appKey !== 'string'
      || typeof o.displayName !== 'string'
      || typeof o.version !== 'string'
      || typeof o.bundleUrl !== 'string'
      || typeof o.bundleSha256 !== 'string'
      || typeof o.signatureB64 !== 'string'
      || typeof o.requiresDerApi !== 'string'
    ) {
      return [];
    }
    return [{
      appId: o.appId, appKey: o.appKey, displayName: o.displayName,
      module: typeof o.module === 'string' ? o.module : null,
      version: o.version, bundleUrl: o.bundleUrl,
      bundleSha256: o.bundleSha256, signatureB64: o.signatureB64,
      requiresDerApi: o.requiresDerApi,
      iconUrl: typeof o.iconUrl === 'string' ? o.iconUrl : null,
      hostKind: parseHostKind(o.hostKind),
      source: parseSource(o.source),
      trustLevel: parseTrustLevel(o.trustLevel),
      launchUrl: typeof o.launchUrl === 'string' ? o.launchUrl : null,
      launchMode: parseLaunchMode(o.hostKind, o.launchMode),
      needsCrossOriginIsolation: o.needsCrossOriginIsolation === true,
    }];
  });
}

function parseLaunchMode(hostKind: unknown, raw: unknown): LaunchMode | null {
  if (hostKind !== 'DHIS2_IFRAME') return null;
  return raw === 'IFRAME' ? 'IFRAME' : 'DEEPLINK';
}

function parseHostKind(raw: unknown): HostKind {
  return raw === 'DHIS2_IFRAME' ? 'DHIS2_IFRAME' : 'DER_ESM';
}
function parseSource(raw: unknown): AppSource {
  if (raw === 'DER_BUILTIN' || raw === 'CENTRAL_SYNC') return raw;
  return 'MANUAL_UPLOAD';
}
function parseTrustLevel(raw: unknown): TrustLevel {
  return raw === 'UNSIGNED' ? 'UNSIGNED' : 'SIGNED';
}

/**
 * Fetch the full launcher catalogue — unions the ADR-0037 signed
 * bundle catalogue (`/edge-api/v1/apps`) with the ADR-0005 DHIS2
 * custom apps (`/edge-api/v1/apps/installed`). Without the merge,
 * DHIS2 apps installed by an admin on the server are invisible to
 * the device launcher; operators see the app under /admin/apps
 * but can't open it from the client. Kept outside the hook so the
 * bundle installer can revalidate metadata after an administrator
 * replaces an app without changing its version.
 */
const CATALOGUE_VAULT_NS = 'apps';
const CATALOGUE_VAULT_KEY = 'catalogue';

export async function fetchAppCatalogue(): Promise<CatalogueApp[]> {
  const headers: Record<string, string> = { Accept: 'application/json' };
  const device = readDeviceHeader();
  if (device) headers['X-DER-Device-Id'] = device;
  const init: RequestInit = {
    credentials: 'include', cache: 'no-store', headers,
  };
  const [signedRes, dhis2Res] = await Promise.all([
    fetchJsonWithStatus('/edge-api/v1/apps', init),
    fetchJsonWithStatus('/edge-api/v1/apps/installed', init),
  ]);

  // If both endpoints failed due to network error (DER Server OFF),
  // fall back to the last verified catalogue persisted in DER Storage Vault
  // so installed apps stay visible in the launcher and openable offline.
  if (signedRes.networkError && dhis2Res.networkError) {
    const cached = await vaultGet<CatalogueApp[]>(CATALOGUE_VAULT_NS, CATALOGUE_VAULT_KEY)
      .catch(() => null);
    return Array.isArray(cached) ? cached : [];
  }

  const signed = sanitize(signedRes.data);
  const dhis2 = sanitizeDhis2(dhis2Res.data);
  // Dedupe strictly by (hostKind, appKey) across both lists AND within each
  // list so a DER-native app (DER_ESM) and an installed DHIS2 app with the
  // same key (e.g. `capture`) appear once each in their own launcher section.
  const byHostAndKey = new Map<string, CatalogueApp>();
  for (const app of signed) {
    byHostAndKey.set(`${app.hostKind}:${app.appKey}`, app);
  }
  for (const app of dhis2) {
    const k = `${app.hostKind}:${app.appKey}`;
    if (!byHostAndKey.has(k)) {
      byHostAndKey.set(k, app);
    }
  }
  const merged = Array.from(byHostAndKey.values());
  if (merged.length > 0) {
    void vaultSet(CATALOGUE_VAULT_NS, CATALOGUE_VAULT_KEY, merged).catch(() => undefined);
  }
  return merged;
}

async function fetchJsonWithStatus(
  url: string,
  init: RequestInit,
): Promise<{ data: unknown; networkError: boolean }> {
  try {
    const r = await fetch(url, init);
    if (!r.ok) return { data: null, networkError: r.status === 503 };
    return { data: await r.json(), networkError: false };
  } catch {
    return { data: null, networkError: true };
  }
}

/**
 * Normalise a `/edge-api/v1/apps/installed` row (DHIS2 custom app,
 * ADR-0005) into the launcher's {@link CatalogueApp} shape. These
 * apps are always `DHIS2_IFRAME` + `DEEPLINK` since they serve raw
 * HTML out of `/dhis-web-<appKey>/`.
 */
function sanitizeDhis2(raw: unknown): CatalogueApp[] {
  if (!Array.isArray(raw)) return [];
  return raw.flatMap((r): CatalogueApp[] => {
    if (!r || typeof r !== 'object') return [];
    const o = r as Record<string, unknown>;
    if (typeof o.appId !== 'string'
      || typeof o.appKey !== 'string'
      || typeof o.version !== 'string') {
      return [];
    }
    // /edge-api/v1/apps/installed returns all installed_app rows including
    // DER_ESM bundles and disabled apps. Never re-tag DER_ESM rows as
    // DHIS2_IFRAME (that produced duplicate `dhis2-app-capture` keys in
    // DerAppLauncher) and omit disabled apps.
    if (o.enabled === false || o.hostKind === 'DER_ESM') {
      return [];
    }
    const displayName = typeof o.displayName === 'string'
      ? o.displayName : o.appKey;
    const deepLink = `/dhis-web-${o.appKey}/`;
    // iconUrl is derived server-side from manifest.webapp (see
    // AppsController.InstalledAppResponse.iconUrlFrom) — each DHIS2
    // app declares its own icon path (`dhis2-app-icon.png`,
    // `icon.png`, `img/icons/app_logo_48x48.png`, ...). Apps
    // whose manifest has no `icons` entry fall through to the
    // generic default; the launcher tile's <img> onError handler
    // shows the placeholder if the file 404s.
    const iconUrl = typeof o.iconUrl === 'string' && o.iconUrl
      ? o.iconUrl
      : null;
    return [{
      appId: o.appId,
      appKey: o.appKey,
      displayName,
      module: null,
      version: o.version,
      bundleUrl: deepLink,
      bundleSha256: '',
      signatureB64: '',
      requiresDerApi: '',
      iconUrl,
      hostKind: 'DHIS2_IFRAME',
      source: 'MANUAL_UPLOAD',
      trustLevel: 'UNSIGNED',
      launchUrl: deepLink,
      launchMode: 'DEEPLINK',
      needsCrossOriginIsolation: o.needsCrossOriginIsolation === true,
    }];
  });
}

function readDeviceHeader(): string | null {
  try {
    return window.localStorage.getItem('der_device_id');
  } catch {
    return null;
  }
}

/**
 * Fetches the DER app catalogue from
 * `/edge-api/v1/apps` once per `enabled` transition from false→true.
 * Returns an empty list while loading and on any error — the
 * launcher stays usable when no apps are installed or the server
 * isn't reachable. C-UI-5a only reads the catalogue; bundle fetch
 * + install + mount land in C-UI-5b.
 */
export function useAppCatalogue(enabled: boolean): CatalogueResult {
  const [apps, setApps] = useState<readonly CatalogueApp[]>([]);
  const [loading, setLoading] = useState(false);
  useEffect(() => {
    if (!enabled) return;
    let cancelled = false;
    setLoading(true);
    (async (): Promise<void> => {
      try {
        // `cache: 'no-store'` — the catalogue is the client's
        // source of truth for app version + bundleSha256; a stale
        // browser-cached response can sustain a stale IDB bundle
        // for hours even after the operator uploaded a new build.
        const current = await fetchAppCatalogue();
        if (!cancelled) setApps(current);
      } catch {
        // offline / server down — stay empty.
      } finally {
        if (!cancelled) setLoading(false);
      }
    })();
    return () => { cancelled = true; };
  }, [enabled]);
  return { apps, loading };
}
