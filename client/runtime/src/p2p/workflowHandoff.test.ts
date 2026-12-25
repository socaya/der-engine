import { afterEach, beforeEach, describe, it, expect, vi } from 'vitest';

import { WorkflowHandoff, type RunAdvancePayload } from './workflowHandoff';
import type { DppCapabilities } from './derPeerProtocol';
import type { P2PConnectionStatus, P2PMessage, P2PSession } from './types';

/**
 * Cold-receiver run-snapshot catch-up (audit gap #5, final slice).
 *
 * When a workflow baton (run-advance frame) arrives on a device that
 * doesn't yet know the run -- because the device just came online,
 * because it was never previously involved, or because the sender
 * routed to it blindly -- the receiver treats it as Case 3 of the
 * ADR-0038 flow: queue into {@code workflow_import_inbox} so the
 * eventual step owner picks it up on reconnect.
 *
 * The {@link RunAdvancePayload#runSnapshot} field exists exactly for
 * this case: the sender attaches the full current run state so the
 * receiver's inbox entry carries enough to resume the run without
 * needing a second round-trip to the originator.
 */

type Listener<T> = (arg: T) => void;

class FakeMgr {
  readonly localDevice: string;
  readonly remoteDevice: string;
  private partner: FakeMgr | null = null;
  private msgs: Array<Listener<P2PMessage>> = [];
  private status: Array<Listener<P2PSession>> = [];
  private _session: P2PSession;
  constructor(local: string, remote: string) {
    this.localDevice = local;
    this.remoteDevice = remote;
    this._session = this.build('idle');
  }
  pair(o: FakeMgr): void { this.partner = o; o.partner = this; }
  goConnected(): void {
    this._session = this.build('connected');
    this.status.forEach((l) => l(this._session));
  }
  onMessage(cb: Listener<P2PMessage>): () => void {
    this.msgs.push(cb);
    return () => { this.msgs = this.msgs.filter((x) => x !== cb); };
  }
  onStatus(cb: Listener<P2PSession>): () => void {
    this.status.push(cb);
    return () => { this.status = this.status.filter((x) => x !== cb); };
  }
  onError(_cb: (e: Error, phase: string) => void): () => void {
    return () => undefined;
  }
  send(msg: P2PMessage): void {
    const p = this.partner;
    if (!p) return;
    queueMicrotask(() => p.msgs.forEach((l) => l(msg)));
  }
  session(): P2PSession { return this._session; }
  private build(status: P2PConnectionStatus): P2PSession {
    return {
      sessionId: `s-${this.localDevice}`, localDevice: this.localDevice,
      remoteDevice: this.remoteDevice, role: 'initiator', status,
      lastChangeAt: new Date().toISOString(), kind: 'data',
    } as unknown as P2PSession;
  }
}

function caps(device: string): DppCapabilities {
  return {
    deviceId: device,
    capabilities: ['workflow', 'journal', 'control'],
    ownsSteps: [],
  };
}

async function tickAFew(): Promise<void> {
  for (let i = 0; i < 10; i += 1) await Promise.resolve();
}

describe('WorkflowHandoff receiver (cold-receiver catch-up)', () => {
  let a: FakeMgr;
  let b: FakeMgr;
  let handoffA: WorkflowHandoff;
  let handoffB: WorkflowHandoff;
  let fetchMock: ReturnType<typeof vi.fn>;

  beforeEach(() => {
    a = new FakeMgr('device-A', 'device-B');
    b = new FakeMgr('device-B', 'device-A');
    a.pair(b);

    fetchMock = vi.fn().mockResolvedValue({ ok: true, status: 202 });
    vi.stubGlobal('fetch', fetchMock);

    handoffA = new WorkflowHandoff(a as never, caps('device-A'));
    handoffB = new WorkflowHandoff(b as never, caps('device-B'));
    a.goConnected();
    b.goConnected();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    try { window.localStorage.clear(); } catch { /* no DOM */ }
  });

  it('Case 1 -- nextOwner equals the local device, POSTs the contribution to /contribute', async () => {
    await tickAFew();
    // B is the receiver. A sends a run-advance with nextOwner=device-B.
    const payload: RunAdvancePayload = {
      runId: 'r-1', workflowId: 'wf-1',
      completedStep: 's1', nextStep: 's2',
      nextOwner: 'device-B',
      contribution: { bp: '120/80' },
      businessKey: 'patient-42',
    };
    const result = await handoffA.pushRunAdvance(payload);
    await tickAFew();

    expect(result.status).toBe('applied');
    // B's fetch was invoked on /contribute with the originator attribution.
    const call = fetchMock.mock.calls.find(
      (c) => String(c[0]).includes('/contribute'));
    expect(call, 'contribute POST must have fired on receiver').toBeDefined();
    const [url, opts] = call!;
    expect(url).toContain('/edge-api/v1/workflows/runs/r-1/steps/s1/contribute');
    expect((opts as RequestInit).method).toBe('POST');
    const h = (opts as RequestInit).headers as Record<string, string>;
    expect(h['X-DER-Device-Id']).toBe('device-B');
    expect(h['X-DER-On-Behalf-Of']).toBe('device-A');
    const body = JSON.parse((opts as RequestInit).body as string);
    expect(body.runId).toBe('r-1');
    expect(body.payload).toEqual({ bp: '120/80' });
  });

  it('Case 3 -- nextOwner unknown + runSnapshot attached -> queued to workflow_import_inbox with the snapshot', async () => {
    await tickAFew();
    const payload: RunAdvancePayload = {
      runId: 'r-cold', workflowId: 'wf-1',
      completedStep: 's1', nextStep: 's2',
      nextOwner: 'device-UNKNOWN',       // not in B's route table
      contribution: { triage: 'urgent' },
      businessKey: 'patient-99',
      runSnapshot: {                     // full run state for cold catch-up
        runId: 'r-cold',
        state: 'IN_PROGRESS',
        steps: [
          { stepId: 's1', status: 'DONE',  owner: 'device-A' },
          { stepId: 's2', status: 'READY', owner: 'device-UNKNOWN' },
        ],
      },
    };
    const result = await handoffA.pushRunAdvance(payload);
    await tickAFew();

    expect(result.status).toBe('applied');
    const inboxCall = fetchMock.mock.calls.find(
      (c) => String(c[0]).includes('/workflows/import') && String(c[0]).includes('inbox=true'));
    expect(inboxCall, 'inbox POST must have fired on cold receiver').toBeDefined();
    const [url, opts] = inboxCall!;
    expect(url).toContain('fromLabel=relay-device-A');
    expect((opts as RequestInit).method).toBe('POST');
    const body = JSON.parse((opts as RequestInit).body as string);
    expect(body.runId).toBe('r-cold');
    expect(body.nextOwner).toBe('device-UNKNOWN');
    // The snapshot survives the trip so the receiving edge has enough
    // to render the run without needing another round-trip to the originator.
    expect(body.snapshot).toEqual(payload.runSnapshot);
  });

  it('Case 3 -- no snapshot attached: the inbox entry still queues with snapshot=undefined', async () => {
    await tickAFew();
    const result = await handoffA.pushRunAdvance({
      runId: 'r-naked', workflowId: 'wf-1',
      completedStep: 's1', nextStep: 's2',
      nextOwner: 'device-UNKNOWN',
      contribution: { foo: 1 },
      businessKey: 'bk',
      // no runSnapshot
    });
    await tickAFew();

    expect(result.status).toBe('applied');
    const inboxCall = fetchMock.mock.calls.find(
      (c) => String(c[0]).includes('inbox=true'));
    expect(inboxCall).toBeDefined();
    const body = JSON.parse((inboxCall![1] as RequestInit).body as string);
    expect(body.snapshot).toBeUndefined();
  });

  it('never routes an unknown-run frame to /contribute (only to inbox)', async () => {
    await tickAFew();
    await handoffA.pushRunAdvance({
      runId: 'r-stray', workflowId: 'wf-1',
      completedStep: 's1', nextStep: 's2',
      nextOwner: 'device-UNKNOWN',
      contribution: {}, businessKey: 'bk',
    });
    await tickAFew();

    const stripContrib = fetchMock.mock.calls.filter(
      (c) => String(c[0]).includes('/contribute'));
    expect(stripContrib).toHaveLength(0);
  });

  it('Case 3 -- payload.mergeHint survives into the inbox body (ADR-0042 Phase D)', async () => {
    await tickAFew();
    const result = await handoffA.pushRunAdvance({
      runId: 'r-hint', workflowId: 'wf-1',
      completedStep: 's1', nextStep: 's2',
      nextOwner: 'device-UNKNOWN',
      contribution: { foo: 1 },
      businessKey: 'bk',
      mergeHint: {
        logicalKey: 'EVENT:event-hint-1',
        clientTimestamp: '2026-12-25T10:00:00Z',
      },
    });
    await tickAFew();

    expect(result.status).toBe('applied');
    const inboxCall = fetchMock.mock.calls.find(
      (c) => String(c[0]).includes('inbox=true'));
    expect(inboxCall).toBeDefined();
    const body = JSON.parse((inboxCall![1] as RequestInit).body as string);
    expect(body.mergeHint).toEqual({
      logicalKey: 'EVENT:event-hint-1',
      clientTimestamp: '2026-12-25T10:00:00Z',
    });
  });

  // Silence the unused warning — handoffB is wired for its onMessage side-effect.
  it('receiver handoff is installed (sanity)', () => {
    expect(handoffB.protocol()).toBeDefined();
  });
});
