/**
 * Fetches the WebRTC ICE-server list from the DER server
 * (`GET /edge-api/v1/webrtc/ice-servers`).
 *
 * The server owns the configuration (STUN URLs + optional TURN URLs +
 * credentials, with TURN-REST short-lived credentials when configured).
 * Clients call this once at startup and pass the result to
 * {@link PeerConnectionManager}.
 *
 * Falls back to Google's public STUN when the endpoint is unreachable
 * (dev-time, server offline, admin UI not signed in yet) so a pure-LAN
 * P2P session still succeeds.
 */
export interface IceServerResponse {
  readonly iceServers: RTCIceServer[];
  readonly hasTurn: boolean;
  readonly turnMode: 'none' | 'long-term' | 'rest';
}

export const FALLBACK_STUN_ONLY: RTCIceServer[] = [
  { urls: 'stun:stun.l.google.com:19302' },
];

const ICE_ENDPOINT = '/edge-api/v1/webrtc/ice-servers';

export async function fetchIceServers(opts: {
  readonly deviceId?: string | null;
  readonly fetchImpl?: typeof fetch;
  readonly timeoutMs?: number;
} = {}): Promise<IceServerResponse> {
  const impl = opts.fetchImpl ?? fetch;
  const timeoutMs = opts.timeoutMs ?? 3000;
  const ctl = typeof AbortController === 'function' ? new AbortController() : null;
  const timer = ctl && setTimeout(() => ctl.abort(), timeoutMs);
  try {
    const headers: Record<string, string> = { Accept: 'application/json' };
    if (opts.deviceId) {
      headers['X-DER-Device-Id'] = opts.deviceId;
    }
    const resp = await impl(ICE_ENDPOINT, {
      method: 'GET',
      credentials: 'include',
      headers,
      signal: ctl?.signal,
    });
    if (!resp.ok) {
      return fallback();
    }
    const body = await resp.json() as Partial<IceServerResponse>;
    if (!Array.isArray(body.iceServers) || body.iceServers.length === 0) {
      return fallback();
    }
    return {
      iceServers: body.iceServers as RTCIceServer[],
      hasTurn: Boolean(body.hasTurn),
      turnMode: (body.turnMode ?? 'none') as 'none' | 'long-term' | 'rest',
    };
  } catch {
    return fallback();
  } finally {
    if (timer) {
      clearTimeout(timer);
    }
  }
}

function fallback(): IceServerResponse {
  return { iceServers: FALLBACK_STUN_ONLY, hasTurn: false, turnMode: 'none' };
}
