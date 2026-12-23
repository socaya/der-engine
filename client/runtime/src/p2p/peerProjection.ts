import { listByKind, type QueueEntry } from '../offline/queue';

/**
 * Proposal §1.6, §2.8, §3.3 — Offline Peer Handoff Projection.
 *
 * Bridges buffered `kind: 'peer-handoff'` entries in Peer B's local IndexedDB
 * queue into the live Capture / Workflow UI so Peer B can immediately inspect
 * Peer A's completed stage/section and continue the next stage while DER Server
 * is still unavailable.
 */

export interface PeerHandedOffItem {
  readonly queueId: number;
  readonly operationId?: string;
  readonly runId: string;
  readonly workflowId?: string;
  readonly businessKey?: string;
  readonly completedStep?: string;
  readonly nextStep?: string;
  readonly sourceDevice: string;
  readonly originUserId?: string;
  readonly contribution: unknown;
  readonly receivedAt: string;
}

export async function listPeerHandedOffItems(): Promise<PeerHandedOffItem[]> {
  const entries: QueueEntry[] = await listByKind('peer-handoff');
  const out: PeerHandedOffItem[] = [];
  for (const e of entries) {
    const body = (e.body ?? {}) as Record<string, unknown>;
    const runId = typeof body.runId === 'string'
      ? body.runId
      : extractRunIdFromUrl(e.url);
    out.push({
      queueId: e.id,
      operationId: e.operationId,
      runId,
      workflowId: typeof body.workflowId === 'string' ? body.workflowId : undefined,
      businessKey: typeof body.businessKey === 'string' ? body.businessKey : undefined,
      completedStep: typeof body.stepId === 'string'
        ? body.stepId
        : (typeof body.completedStep === 'string' ? body.completedStep : undefined),
      nextStep: typeof body.nextStep === 'string' ? body.nextStep : undefined,
      sourceDevice: e.sourceDevice ?? e.headers?.['X-DER-On-Behalf-Of'] ?? 'peer',
      originUserId: e.userId,
      contribution: body.payload ?? body.contribution ?? body,
      receivedAt: e.createdAt,
    });
  }
  return out;
}

export function subscribePeerHandoffs(
  listener: (detail: Record<string, unknown>) => void,
): () => void {
  if (typeof window === 'undefined') return () => undefined;
  const handler = (ev: Event) => {
    const custom = ev as CustomEvent<Record<string, unknown>>;
    listener(custom.detail ?? {});
  };
  window.addEventListener('der:peer-handoff-buffered', handler);
  return () => window.removeEventListener('der:peer-handoff-buffered', handler);
}

function extractRunIdFromUrl(url: string): string {
  const m = /\/workflows\/runs\/([^/]+)/.exec(url);
  return m ? decodeURIComponent(m[1]!) : 'unknown-run';
}
