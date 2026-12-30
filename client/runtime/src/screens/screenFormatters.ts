/**
 * Shared presentation helpers for DER Client operator screens:
 * human-readable timestamps, role descriptions, audit event labels,
 * latency badges, and camelCase key formatting.
 */

export function formatReadableDateTime(iso: string | null | undefined): string {
  if (!iso) return '—';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return iso;
  try {
    return new Intl.DateTimeFormat(undefined, {
      year: 'numeric',
      month: 'short',
      day: '2-digit',
      hour: '2-digit',
      minute: '2-digit',
      second: '2-digit',
    }).format(d);
  } catch {
    return iso;
  }
}

export function formatRelativeTime(iso: string | null | undefined, nowMs = Date.now()): string {
  if (!iso) return '';
  const ts = Date.parse(iso);
  if (Number.isNaN(ts)) return '';
  const diffSec = Math.round((ts - nowMs) / 1000);
  const abs = Math.abs(diffSec);
  const future = diffSec > 0;
  let span: string;
  if (abs < 60) {
    span = `${abs}s`;
  } else if (abs < 3600) {
    span = `${Math.floor(abs / 60)}m`;
  } else if (abs < 86400) {
    const h = Math.floor(abs / 3600);
    const m = Math.floor((abs % 3600) / 60);
    span = m > 0 ? `${h}h ${m}m` : `${h}h`;
  } else {
    const days = Math.floor(abs / 86400);
    span = `${days}d`;
  }
  return future ? `in ${span}` : `${span} ago`;
}

export function initialsFor(displayName: string | null | undefined, username: string): string {
  const source = (displayName && displayName.trim()) ? displayName.trim() : username;
  const parts = source.split(/\s+/).filter(Boolean);
  if (parts.length >= 2) {
    return `${parts[0][0]}${parts[1][0]}`.toUpperCase();
  }
  return source.slice(0, 2).toUpperCase();
}

const ROLE_DESCRIPTIONS: Record<string, string> = {
  ADMIN: 'Full edge appliance administration, device approvals, sync policy, and security settings.',
  OPERATOR: 'Offline-first aggregate, event, and tracker data capture plus assigned workflow steps.',
  REVIEWER: 'Review conflicting submissions, inspect validation errors, and approve resolutions.',
  VIEWER: 'Read-only access to facility summaries and local operational status.',
};

export function describeRole(role: string): string {
  return ROLE_DESCRIPTIONS[role.toUpperCase()] ?? 'Custom edge role assigned by an administrator.';
}

const EVENT_LABELS: Record<string, string> = {
  SIGN_IN_SUCCESS: 'Signed in',
  SIGN_IN_FAILURE: 'Failed sign-in attempt',
  SIGN_IN_RATE_LIMITED: 'Sign-in rate limited',
  SIGN_OUT: 'Signed out',
  PASSWORD_CHANGED: 'Password updated',
  USER_CREATED: 'Account created',
  USER_UPDATED: 'Account updated',
  DEVICE_ENROLLED: 'Device enrolled',
  DEVICE_APPROVED: 'Device approved',
  DEVICE_REVOKED: 'Device revoked',
  DATA_SUBMITTED: 'Data submitted',
  WORKFLOW_CONTRIBUTION: 'Workflow step submitted',
  WORKFLOW_COMPLETED: 'Workflow run completed',
  CONFLICT_RESOLVED: 'Conflict resolved',
  JOURNAL_RETENTION_PURGE: 'Journal retention cleanup',
};

export function formatEventType(code: string): string {
  if (EVENT_LABELS[code]) return EVENT_LABELS[code];
  return code
    .toLowerCase()
    .split('_')
    .map((w) => (w ? w[0].toUpperCase() + w.slice(1) : ''))
    .join(' ');
}

const NETWORK_KEY_LABELS: Record<string, string> = {
  mode: 'Operating mode',
  wanOnline: 'WAN uplink',
  lanOnline: 'Local facility LAN',
  centralReachable: 'Central DHIS2 reachability',
  hostname: 'Edge hostname',
  mdnsName: 'mDNS address',
  ssid: 'Wi-Fi network (SSID)',
  band: 'Frequency band',
  security: 'Wireless encryption',
  channel: 'Radio channel',
  running: 'Broadcast state',
  enabled: 'Access point enabled',
  clientCount: 'Connected Wi-Fi clients',
  iface: 'Wireless interface',
  interface: 'Wireless interface',
  ipv4: 'IPv4 address',
};

export function humanizeKey(key: string): string {
  if (NETWORK_KEY_LABELS[key]) return NETWORK_KEY_LABELS[key];
  return key
    .replace(/([a-z0-9])([A-Z])/g, '$1 $2')
    .replace(/[_-]+/g, ' ')
    .replace(/^./, (c) => c.toUpperCase());
}

export function describeLatency(ms: number): { label: string; tone: 'ok' | 'warn' | 'danger' } {
  if (ms < 150) return { label: 'Fast', tone: 'ok' };
  if (ms < 600) return { label: 'Normal', tone: 'ok' };
  if (ms < 1500) return { label: 'Elevated', tone: 'warn' };
  return { label: 'High latency', tone: 'danger' };
}
