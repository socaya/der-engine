import { useCallback, useEffect, useState } from 'react';
import { vaultGet, vaultSet } from '../offline/vault';
import { listAll as listOfflineQueue, type QueueEntry } from '../offline/queue';

export type DataDomain = 'AGGREGATE' | 'EVENT' | 'TRACKER';

export interface HandoverItem {
  readonly handoverId: string;
  readonly workflowId: string;
  readonly runId: string;
  readonly stepId: string;
  readonly stepOrdinal: number;
  readonly stepName: string;
  readonly workflowName: string;
  readonly businessKey: string;
  readonly subjectLabel: string;
  readonly dataDomain: DataDomain;
  readonly targetAppKey: string;
  readonly deepLinkUrl: string;
  readonly fromUserId: string | null;
  readonly fromDeviceId: string | null;
  readonly toDeviceId: string | null;
  readonly toRole: string | null;
  readonly transport: 'LAN' | 'P2P' | 'OFFLINE_QUEUE';
  readonly status: 'PENDING' | 'DELIVERED' | 'OPENED' | 'COMPLETED' | 'REJECTED';
  readonly note: string | null;
  readonly createdAt: string | null;
  readonly updatedAt: string | null;
}

export interface PendingApprovalItem {
  readonly runId: string;
  readonly workflowId: string;
  readonly workflowName: string;
  readonly businessKey: string;
  readonly state: string;
  readonly boundMetadataKind: string;
  readonly boundMetadataId: string;
  readonly targetAppKey: string | null;
  readonly startedAt: string | null;
  readonly updatedAt: string | null;
}

export interface DomainQueueSnapshot {
  readonly incoming: readonly HandoverItem[];
  readonly tracking: readonly HandoverItem[];
  readonly approvals: readonly PendingApprovalItem[];
  readonly canApprove: boolean;
  readonly queuedOffline: readonly QueueEntry[];
  readonly countsByDomain: Record<DataDomain, number>;
  readonly loading: boolean;
  readonly source: 'LAN' | 'P2P_VAULT';
  readonly refresh: () => Promise<void>;
}

const P2P_VAULT_NS = 'handovers';
const P2P_VAULT_KEY = 'p2p-incoming';

// ── Cross-tab singleton SSE leader for /edge-api/v1/workflows/queue/stream ──
// HTTP/1.1 browsers cap connections at 6 per origin. Opening one EventSource
// per React component or per tab starves /api/* requests in embedded DHIS2
// apps (Capture, Data Visualizer, Dashboard). We elect ONE leader tab across
// the entire browser via navigator.locks and fan out invalidation signals to
// every tab & component via BroadcastChannel + local listener Set.
const queueListeners = new Set<() => void>();
let queueChannel: BroadcastChannel | null = null;
let queueSseStarted = false;
let queueSseActive: EventSource | null = null;
let queueLeaderRelease: (() => void) | null = null;

function notifyQueueListeners(): void {
  for (const fn of queueListeners) {
    try { fn(); } catch { /* ignore */ }
  }
}

function closeActiveQueueSse(): void {
  if (queueSseActive) {
    try { queueSseActive.close(); } catch { /* ignore */ }
    queueSseActive = null;
  }
  if (queueLeaderRelease) {
    const rel = queueLeaderRelease;
    queueLeaderRelease = null;
    rel();
  }
}

function openQueueEventSource(): void {
  if (queueSseActive || typeof EventSource === 'undefined') return;
  try {
    const es = new EventSource('/edge-api/v1/workflows/queue/stream', { withCredentials: true });
    es.addEventListener('queue.invalidate', () => {
      notifyQueueListeners();
      try { queueChannel?.postMessage('queue.invalidate'); } catch { /* ignore */ }
    });
    queueSseActive = es;
  } catch { /* test env or EventSource unavailable */ }
}

function ensureQueueSseBus(): void {
  if (queueSseStarted || typeof window === 'undefined') return;
  queueSseStarted = true;

  if (typeof BroadcastChannel !== 'undefined') {
    try {
      queueChannel = new BroadcastChannel('der-queue-sse-v1');
      queueChannel.onmessage = () => notifyQueueListeners();
    } catch { /* ignore */ }
  }

  window.addEventListener('pagehide', closeActiveQueueSse);
  window.addEventListener('beforeunload', closeActiveQueueSse);

  const locks = (navigator as unknown as {
    locks?: {
      request: (
        name: string,
        cb: () => Promise<void>,
      ) => Promise<void>;
    };
  }).locks;

  if (locks && typeof locks.request === 'function') {
    void locks.request('der-queue-sse-leader', () => new Promise<void>((resolve) => {
      queueLeaderRelease = resolve;
      if (queueListeners.size > 0) {
        openQueueEventSource();
      }
    })).catch(() => {
      openQueueEventSource();
    });
  } else {
    openQueueEventSource();
  }
}

/**
 * Subscribe to server-pushed queue/handover invalidations using the shared
 * cross-tab singleton SSE stream (at most 1 HTTP/1.1 connection browser-wide).
 */
export function subscribeQueueInvalidate(listener: () => void): () => void {
  queueListeners.add(listener);
  ensureQueueSseBus();
  if (queueLeaderRelease && !queueSseActive) {
    openQueueEventSource();
  }
  return () => {
    queueListeners.delete(listener);
    if (queueListeners.size === 0 && queueSseActive) {
      try { queueSseActive.close(); } catch { /* ignore */ }
      queueSseActive = null;
    }
  };
}

function deviceHeaders(): Record<string, string> {
  const h: Record<string, string> = { Accept: 'application/json' };
  try {
    const dev = window.localStorage.getItem('der_device_id');
    if (dev) h['X-DER-Device-Id'] = dev;
  } catch { /* ignore */ }
  return h;
}

export async function handoverFetch<T>(url: string, init?: RequestInit): Promise<T | null> {
  try {
    const r = await fetch(url, {
      credentials: 'include',
      cache: 'no-store',
      headers: { ...deviceHeaders(), ...(init?.headers ?? {}) },
      ...init,
    });
    if (!r.ok) return null;
    return (await r.json()) as T;
  } catch {
    return null;
  }
}

export function inferDomainsForApp(appKey: string): readonly DataDomain[] | null {
  const k = appKey.toLowerCase();
  if (k === 'data-entry' || k === 'aggregate' || k === 'dhis-web-dataentry') {
    return ['AGGREGATE'];
  }
  if (k === 'capture' || k === 'eregisters' || k === 'mu-hiv-tracker' || k === 'adex-flow') {
    return ['EVENT', 'TRACKER'];
  }
  return null;
}

export function queueKindToDomain(kind: string): DataDomain {
  if (kind === 'aggregate') return 'AGGREGATE';
  if (kind === 'event') return 'EVENT';
  return 'TRACKER';
}

export function domainLabel(domain: DataDomain): string {
  switch (domain) {
    case 'AGGREGATE': return 'Aggregate';
    case 'EVENT': return 'Events';
    case 'TRACKER': return 'Tracker';
  }
}

export function appDisplayLabel(key: string): string {
  switch (key) {
    case 'capture': return 'Capture';
    case 'data-entry': return 'Data Entry';
    case 'eregisters': return 'eRegisters';
    case 'mu-hiv-tracker': return 'MU HIV Tracker';
    default: return key;
  }
}

export function formatRelativeTime(iso: string | null): string {
  if (!iso) return '';
  const diffSec = Math.max(0, Math.floor((Date.now() - Date.parse(iso)) / 1000));
  if (diffSec < 60) return `${diffSec}s ago`;
  if (diffSec < 3600) return `${Math.floor(diffSec / 60)}m ago`;
  if (diffSec < 86400) return `${Math.floor(diffSec / 3600)}h ago`;
  return `${Math.floor(diffSec / 86400)}d ago`;
}

export async function readLocalP2pHandovers(): Promise<HandoverItem[]> {
  try {
    const raw = await vaultGet<HandoverItem[]>(P2P_VAULT_NS, P2P_VAULT_KEY);
    return Array.isArray(raw) ? raw : [];
  } catch {
    return [];
  }
}

/**
 * Reconciles any P2P handovers buffered while DER Server was unreachable back
 * to `/edge-api/v1/handovers/p2p-receive` once LAN connectivity returns.
 */
export async function syncBufferedP2pHandoversToServer(): Promise<number> {
  const local = await readLocalP2pHandovers();
  if (local.length === 0) return 0;
  let synced = 0;
  const remaining: HandoverItem[] = [];
  for (const item of local) {
    const res = await handoverFetch('/edge-api/v1/handovers/p2p-receive', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        workflowId: item.workflowId,
        runId: item.runId,
        stepId: item.stepId,
        businessKey: item.businessKey,
        subjectLabel: item.subjectLabel,
        dataDomain: item.dataDomain,
        targetAppKey: item.targetAppKey,
        deepLinkUrl: item.deepLinkUrl,
        toDeviceId: item.toDeviceId,
        toRole: item.toRole,
        transport: 'P2P',
        note: item.note,
      }),
    });
    if (res) {
      synced++;
    } else {
      remaining.push(item);
    }
  }
  if (synced > 0) {
    await vaultSet(P2P_VAULT_NS, P2P_VAULT_KEY, remaining).catch(() => undefined);
  }
  return synced;
}

export async function fetchIncomingHandoverCount(): Promise<number> {
  const res = await handoverFetch<{ count?: number }>('/edge-api/v1/handovers/incoming?limit=50');
  const local = await readLocalP2pHandovers();
  if (res && typeof res.count === 'number') {
    return Math.max(res.count, local.length);
  }
  return local.length;
}

export async function markHandoverOpened(handoverId: string): Promise<void> {
  if (handoverId.startsWith('p2p-')) {
    const local = await readLocalP2pHandovers();
    const updated = local.map((x) =>
      x.handoverId === handoverId ? { ...x, status: 'OPENED' as const } : x);
    await vaultSet(P2P_VAULT_NS, P2P_VAULT_KEY, updated).catch(() => undefined);
    return;
  }
  await handoverFetch(`/edge-api/v1/handovers/${encodeURIComponent(handoverId)}/open`, {
    method: 'POST',
  });
}

export async function approveHandoverRun(runId: string): Promise<boolean> {
  const res = await handoverFetch(`/edge-api/v1/handovers/runs/${encodeURIComponent(runId)}/approve`, {
    method: 'POST',
  });
  return res !== null;
}

export async function rejectHandoverRun(runId: string, reason: string): Promise<boolean> {
  const res = await handoverFetch(`/edge-api/v1/handovers/runs/${encodeURIComponent(runId)}/reject`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ reason }),
  });
  return res !== null;
}

export interface SendManualHandoverInput {
  readonly workflowId: string;
  readonly businessKey: string;
  readonly subjectLabel: string;
  readonly dataDomain: DataDomain;
  readonly targetAppKey: string;
  readonly deepLinkUrl: string;
  readonly toDeviceId: string | null;
  readonly toRole: string | null;
  readonly note: string | null;
}

export async function sendManualHandover(input: SendManualHandoverInput): Promise<boolean> {
  const res = await handoverFetch('/edge-api/v1/handovers/manual', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ ...input, transport: 'LAN' }),
  });
  if (res) {
    if (typeof window !== 'undefined') {
      window.dispatchEvent(new CustomEvent('der:p2p-handover'));
    }
    return true;
  }
  return false;
}

/**
 * React hook returning live incoming handovers, tracking items, pending approvals,
 * and offline-queued captures filtered to the requested data domain(s).
 * Subscribes to both SSE (`queue.invalidate`) and P2P (`der:p2p-handover`) events.
 */
export function useDomainHandovers(
  domains: readonly DataDomain[] | null = null,
): DomainQueueSnapshot {
  const domainKey = domains ? domains.join(',') : 'ALL';
  const [incoming, setIncoming] = useState<HandoverItem[]>([]);
  const [tracking, setTracking] = useState<HandoverItem[]>([]);
  const [approvals, setApprovals] = useState<PendingApprovalItem[]>([]);
  const [canApprove, setCanApprove] = useState(false);
  const [queuedOffline, setQueuedOffline] = useState<QueueEntry[]>([]);
  const [countsByDomain, setCountsByDomain] = useState<Record<DataDomain, number>>({
    AGGREGATE: 0, EVENT: 0, TRACKER: 0,
  });
  const [loading, setLoading] = useState(true);
  const [source, setSource] = useState<'LAN' | 'P2P_VAULT'>('LAN');

  const refresh = useCallback(async () => {
    const allowed = domainKey === 'ALL' ? null : new Set(domainKey.split(','));
    const singleDomainQuery = domains && domains.length === 1
      ? `&domain=${encodeURIComponent(domains[0])}` : '';

    const [incRes, trkRes, appRes, p2pLocal, offlineAll] = await Promise.all([
      handoverFetch<{
        items?: HandoverItem[];
        countsByDomain?: Record<DataDomain, number>;
      }>(`/edge-api/v1/handovers/incoming?limit=50${singleDomainQuery}`),
      handoverFetch<{ items?: HandoverItem[] }>(
        `/edge-api/v1/handovers/tracking?limit=50${singleDomainQuery}`),
      handoverFetch<{
        canApprove?: boolean;
        items?: PendingApprovalItem[];
      }>('/edge-api/v1/handovers/approvals?limit=50'),
      readLocalP2pHandovers(),
      typeof listOfflineQueue === 'function'
        ? listOfflineQueue().catch(() => [] as QueueEntry[])
        : Promise.resolve([] as QueueEntry[]),
    ]);

    const filterDomain = <T extends { dataDomain?: string }>(arr: T[]): T[] => {
      if (!allowed) return arr;
      return arr.filter((x) => allowed.has((x.dataDomain ?? 'TRACKER').toUpperCase()));
    };

    const serverIncoming = incRes?.items ?? [];
    const seenIds = new Set(serverIncoming.map((x) => `${x.runId}:${x.stepId}`));
    const mergedIncoming = filterDomain([
      ...serverIncoming,
      ...p2pLocal.filter((x) => !seenIds.has(`${x.runId}:${x.stepId}`)),
    ]);

    const computedCounts: Record<DataDomain, number> = { AGGREGATE: 0, EVENT: 0, TRACKER: 0 };
    if (incRes?.countsByDomain && !allowed) {
      computedCounts.AGGREGATE = incRes.countsByDomain.AGGREGATE ?? 0;
      computedCounts.EVENT = incRes.countsByDomain.EVENT ?? 0;
      computedCounts.TRACKER = incRes.countsByDomain.TRACKER ?? 0;
    } else {
      for (const item of mergedIncoming) {
        const d = (item.dataDomain ?? 'TRACKER') as DataDomain;
        if (d in computedCounts) computedCounts[d] += 1;
      }
    }

    const filteredOffline = allowed
      ? offlineAll.filter((q) => allowed.has(queueKindToDomain(q.kind)))
      : offlineAll;

    setIncoming(mergedIncoming);
    setTracking(filterDomain(trkRes?.items ?? []));
    setCanApprove(Boolean(appRes?.canApprove));
    setApprovals(appRes?.items ?? []);
    setQueuedOffline(filteredOffline);
    setCountsByDomain(computedCounts);
    setSource(incRes ? 'LAN' : 'P2P_VAULT');
    setLoading(false);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [domainKey]);

  useEffect(() => {
    void refresh();
    const onP2p = (): void => { void refresh(); };
    window.addEventListener('der:p2p-handover', onP2p);
    const unsubSse = subscribeQueueInvalidate(() => { void refresh(); });
    return () => {
      window.removeEventListener('der:p2p-handover', onP2p);
      unsubSse();
    };
  }, [refresh]);

  return {
    incoming,
    tracking,
    approvals,
    canApprove,
    queuedOffline,
    countsByDomain,
    loading,
    source,
    refresh,
  };
}
