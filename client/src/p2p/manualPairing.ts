import type { SignalingBackend } from './signalingBackend';
import type { PeerChannelKind, PeerSessionSummary, PendingOffer, RemoteIceCandidate } from './types';

/**
 * Zero-server offline WebRTC peer pairing (manual copy-paste / QR code).
 *
 * When DER Server is completely OFF and two devices have no prior mesh
 * link for P-sig relay, they can exchange a single Offer code and a
 * single Answer code out-of-band (QR scan, Bluetooth share, LAN chat,
 * or copy-paste). Because PeerConnectionManager waits for ICE gathering
 * to embed local LAN host candidates inside the SDP, no signaling server
 * or trickle ICE is required — the direct RTCDataChannel opens as soon
 * as the initiator pastes the responder's Answer code.
 */

export interface ManualPairingToken {
  readonly v: 1;
  readonly kind: 'offer' | 'answer';
  readonly sessionId: string;
  readonly deviceId: string;
  readonly sdp: string;
}

export function encodePairingToken(token: ManualPairingToken): string {
  const json = JSON.stringify(token);
  const bytes = new TextEncoder().encode(json);
  let bin = '';
  for (let i = 0; i < bytes.length; i += 1) {
    bin += String.fromCharCode(bytes[i]);
  }
  return 'DER1:' + btoa(bin).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

export function decodePairingToken(raw: string): ManualPairingToken {
  const trimmed = raw.trim();
  const payload = trimmed.startsWith('DER1:') ? trimmed.slice(5) : trimmed;
  if (!payload) {
    throw new Error('Pairing code is empty');
  }
  const b64 = payload.replace(/-/g, '+').replace(/_/g, '/');
  const padded = b64 + '='.repeat((4 - (b64.length % 4)) % 4);
  let json: string;
  try {
    const bin = atob(padded);
    const bytes = new Uint8Array(bin.length);
    for (let i = 0; i < bin.length; i += 1) {
      bytes[i] = bin.charCodeAt(i);
    }
    json = new TextDecoder().decode(bytes);
  } catch {
    throw new Error('Invalid pairing code format');
  }
  let parsed: Partial<ManualPairingToken>;
  try {
    parsed = JSON.parse(json) as Partial<ManualPairingToken>;
  } catch {
    throw new Error('Pairing code is corrupted');
  }
  if (parsed.v !== 1
      || (parsed.kind !== 'offer' && parsed.kind !== 'answer')
      || typeof parsed.sessionId !== 'string' || !parsed.sessionId
      || typeof parsed.deviceId !== 'string' || !parsed.deviceId
      || typeof parsed.sdp !== 'string' || !parsed.sdp) {
    throw new Error('Pairing code is missing required fields');
  }
  return parsed as ManualPairingToken;
}

/**
 * In-memory SignalingBackend for zero-server manual/QR pairing.
 * Captures the locally generated SDP offer/answer so the UI can display
 * it as a compact pairing code, and accepts the remote SDP answer once
 * pasted back by the operator.
 */
export class ManualSignalingBackend implements SignalingBackend {
  readonly kind = 'relay' as const;

  private readonly localDevice: string;
  private readonly sessionId: string;
  private initiatorDevice: string;
  private responderDevice: string;
  private sdpOffer = '';
  private sdpAnswer: string | null = null;
  private state: PeerSessionSummary['state'] = 'OFFERED';

  constructor(localDevice: string, remoteDevice: string, sessionId?: string) {
    this.localDevice = localDevice;
    this.initiatorDevice = localDevice;
    this.responderDevice = remoteDevice;
    this.sessionId = sessionId ?? `offline-${crypto.randomUUID()}`;
  }

  getSessionId(): string {
    return this.sessionId;
  }

  getOfferCode(): string {
    if (!this.sdpOffer) {
      throw new Error('Offer has not been generated yet');
    }
    return encodePairingToken({
      v: 1,
      kind: 'offer',
      sessionId: this.sessionId,
      deviceId: this.localDevice,
      sdp: this.sdpOffer,
    });
  }

  getAnswerCode(): string {
    if (!this.sdpAnswer) {
      throw new Error('Answer has not been generated yet');
    }
    return encodePairingToken({
      v: 1,
      kind: 'answer',
      sessionId: this.sessionId,
      deviceId: this.localDevice,
      sdp: this.sdpAnswer,
    });
  }

  /** Initiator calls this when the responder's Answer code is pasted in. */
  supplyRemoteAnswer(answerToken: ManualPairingToken): void {
    if (answerToken.kind !== 'answer') {
      throw new Error('Expected an Answer code from the peer device');
    }
    if (answerToken.sessionId !== this.sessionId) {
      throw new Error('Answer code belongs to a different pairing session');
    }
    this.responderDevice = answerToken.deviceId;
    this.sdpAnswer = answerToken.sdp;
    this.state = 'ANSWERED';
  }

  async offer(
    responderDevice: string,
    sdpOffer: string,
    _kind?: PeerChannelKind,
  ): Promise<string> {
    this.initiatorDevice = this.localDevice;
    this.responderDevice = responderDevice;
    this.sdpOffer = sdpOffer;
    this.state = 'OFFERED';
    return this.sessionId;
  }

  async answer(_sessionId: string, sdpAnswer: string): Promise<void> {
    this.sdpAnswer = sdpAnswer;
    this.state = 'ANSWERED';
  }

  async complete(_sessionId: string): Promise<void> {
    this.state = 'COMPLETED';
  }

  async pending(): Promise<PendingOffer[]> {
    return [];
  }

  async session(
    _sessionId: string,
  ): Promise<PeerSessionSummary & { sdpOffer: string; sdpAnswer: string | null }> {
    return {
      sessionId: this.sessionId,
      initiatorDevice: this.initiatorDevice,
      responderDevice: this.responderDevice,
      state: this.state,
      kind: 'data',
      createdAt: new Date().toISOString(),
      completedAt: this.state === 'COMPLETED' ? new Date().toISOString() : null,
      sdpOffer: this.sdpOffer,
      sdpAnswer: this.sdpAnswer,
    };
  }

  async postIce(
    _sessionId: string,
    _candidateSdp: string,
    _sdpMid: string | null,
    _sdpMLineIndex: number | null,
  ): Promise<void> {
    // ICE candidates are already gathered into the SDP offer/answer.
  }

  async pullIce(_sessionId: string, _since: number): Promise<RemoteIceCandidate[]> {
    return [];
  }
}
