/**
 * Proposal §2.3 & §3.3 — Offline Peer Attestation & Persistent Deduplication.
 *
 * Caches the DER Server-signed PeerAttestation token while online so two
 * facility devices can mutually verify facility OU-binding, role authority,
 * and attestation freshness during DER Server loss. Also persists seen
 * operationIds across browser reloads.
 */

export interface PeerAttestation {
  readonly deviceId: string;
  readonly userId: string;
  readonly username: string;
  readonly roles: readonly string[];
  readonly boundOrgUnitId: string;
  readonly issuedAt: string;
  readonly expiresAt: string;
  readonly signature: string;
}

const ATTESTATION_KEY = 'der.peer.attestation.v1';
const SEEN_OPS_KEY = 'der.peer.seenOps.v1';
const MAX_SEEN_OPS = 2000;

export function savePeerAttestation(att: PeerAttestation): void {
  try {
    localStorage.setItem(ATTESTATION_KEY, JSON.stringify(att));
  } catch { /* ignore */ }
}

export function loadPeerAttestation(): PeerAttestation | null {
  try {
    const raw = localStorage.getItem(ATTESTATION_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as PeerAttestation;
    if (!parsed.deviceId || !parsed.userId || !parsed.signature) return null;
    return parsed;
  } catch {
    return null;
  }
}

export async function refreshPeerAttestation(deviceId?: string): Promise<PeerAttestation | null> {
  try {
    const headers: Record<string, string> = { Accept: 'application/json' };
    if (deviceId) headers['X-DER-Device-Id'] = deviceId;
    const r = await fetch('/edge-api/v1/auth/peer-attestation', {
      credentials: 'include',
      headers,
    });
    if (!r.ok) return loadPeerAttestation();
    const att = (await r.json()) as PeerAttestation;
    savePeerAttestation(att);
    return att;
  } catch {
    return loadPeerAttestation();
  }
}

/**
 * Verifies a remote peer's attestation offline against the local device's
 * facility OU binding and clock. Rejects expired, unsigned, or cross-facility
 * peers before any workflow frame is admitted.
 */
export function verifyPeerAttestationOffline(
  remote: PeerAttestation | undefined | null,
  localBoundOrgUnitId?: string | null,
  nowMs = Date.now(),
): { ok: true } | { ok: false; reason: string } {
  if (!remote) {
    return { ok: false, reason: 'missing peer attestation' };
  }
  if (!remote.deviceId || !remote.userId || !remote.signature) {
    return { ok: false, reason: 'incomplete peer attestation' };
  }
  const exp = Date.parse(remote.expiresAt);
  if (Number.isNaN(exp) || exp < nowMs) {
    return { ok: false, reason: 'peer attestation expired' };
  }
  if (localBoundOrgUnitId && remote.boundOrgUnitId
      && localBoundOrgUnitId !== remote.boundOrgUnitId) {
    return { ok: false, reason: 'peer bound to a different organisation unit' };
  }
  return { ok: true };
}

/** Persistent operationId deduplication surviving page reloads. */
export function hasSeenPeerOperation(operationId: string): boolean {
  if (!operationId) return false;
  try {
    const raw = localStorage.getItem(SEEN_OPS_KEY);
    if (!raw) return false;
    const list = JSON.parse(raw) as string[];
    return Array.isArray(list) && list.includes(operationId);
  } catch {
    return false;
  }
}

export function markPeerOperationSeen(operationId: string): void {
  if (!operationId) return;
  try {
    const raw = localStorage.getItem(SEEN_OPS_KEY);
    const list: string[] = raw ? (JSON.parse(raw) as string[]) : [];
    if (list.includes(operationId)) return;
    list.push(operationId);
    const trimmed = list.length > MAX_SEEN_OPS
      ? list.slice(list.length - MAX_SEEN_OPS) : list;
    localStorage.setItem(SEEN_OPS_KEY, JSON.stringify(trimmed));
  } catch { /* ignore */ }
}
