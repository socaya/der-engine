/**
 * Pure formatting + humanising helpers used across admin-ui screens.
 *
 * Extracted from screens/shared.tsx during Phase 6 decomposition.
 * No React dependencies -- safe to import from anywhere.
 */

// ----- bytes / duration / time ago / date ----------------------------

export function fmtBytes(n?: number): string {
  if (n == null) return '—';
  const u = ['B', 'KB', 'MB', 'GB', 'TB'];
  let i = 0; let v = n;
  while (v >= 1024 && i < u.length - 1) { v /= 1024; i += 1; }
  return `${v.toFixed(v >= 10 ? 0 : 1)} ${u[i]}`;
}

export function fmtDur(ms?: number | null): string {
  if (ms == null) return '—';
  const s = Math.round(ms / 1000);
  if (s < 60) return `${s}s`;
  const m = Math.floor(s / 60);
  if (m < 60) return `${m}m ${s % 60}s`;
  const h = Math.floor(m / 60);
  return `${h}h ${m % 60}m`;
}

export function fmtAgo(from: string | null | undefined): string {
  if (!from) return '—';
  const d = Date.parse(from);
  if (isNaN(d)) return '—';
  const sec = Math.max(0, Math.round((Date.now() - d) / 1000));
  if (sec < 60) return `${sec}s ago`;
  if (sec < 3600) return `${Math.round(sec / 60)}m ago`;
  if (sec < 86400) return `${Math.round(sec / 3600)}h ago`;
  return `${Math.round(sec / 86400)}d ago`;
}

export function fmtDate(iso: string | null | undefined): string {
  if (!iso) return '—';
  const d = new Date(iso);
  if (isNaN(d.getTime())) return '—';
  return d.toLocaleString(undefined, {
    day: '2-digit', month: 'short', year: 'numeric',
    hour: '2-digit', minute: '2-digit',
  });
}

// ----- Quartz job / state / trigger humanisers -----------------------

const JOB_LABELS: Readonly<Record<string, string>> = {
  METADATA_SYNC_FULL: 'Pull latest metadata',
  METADATA_SYNC_INCR: 'Pull metadata updates',
  JOURNAL_WORKER_DRAIN: 'Push outgoing data',
  AGGREGATE_DATA_PUSH: 'Push aggregate data',
  AGGREGATE_DATA_PULL: 'Pull aggregate data',
  TRACKER_DATA_PUSH: 'Push tracker records',
  EVENT_DATA_PUSH: 'Push event data',
  ANALYTICS_REFRESH: 'Rebuild analytics tables',
  REFERRAL_INBOX_POLL: 'Check incoming referrals',
  BACKUP_ROUTINE_DRAIN: 'Rotate backups',
  COMPAT_REFRESH: 'Check DHIS2 compatibility',
  DRIFT_SNAPSHOT: 'Check metadata changes',
};

/** Humanise a Quartz job name like `METADATA_SYNC_FULL`. Falls back
 *  to Title-Case of the raw constant when no mapping exists. */
export function humaniseJob(name: string | undefined | null): string {
  if (!name) return '—';
  const mapped = JOB_LABELS[name];
  if (mapped) return mapped;
  return name
    .toLowerCase()
    .split(/[_\s]+/)
    .filter(Boolean)
    .map((w, i) => (i === 0 ? w.charAt(0).toUpperCase() + w.slice(1) : w))
    .join(' ');
}

const STATE_LABELS: Readonly<Record<string, string>> = {
  PENDING: 'Waiting to send',
  IN_FLIGHT: 'In transit',
  CENTRAL_ACCEPTED: 'Accepted by DHIS2',
  CENTRAL_REJECTED: 'Rejected by DHIS2',
  RETRYABLE: 'Will retry',
  UNKNOWN_OUTCOME: 'Unknown response',
  CONFLICT_REVIEW: 'Needs review',
  SUCCEEDED: 'Succeeded',
  SUCCESS: 'Succeeded',
  FAILED: 'Failed',
  FAILURE: 'Failed',
  ERROR: 'Failed',
  QUEUED: 'Queued',
  RUNNING: 'Running',
  PAUSED: 'Paused',
  RESOLVED: 'Resolved',
  SCHEDULED: 'Scheduled',
};

/** Humanise a scheduled_job_run.triggered_by column:
 *  - "SCHEDULED" -> "Scheduled" (cron fired it)
 *  - anything else is a username -- preserve it exactly so admins see
 *    who kicked off the run. */
export function humaniseTrigger(value: string | undefined | null): string {
  if (!value) return '—';
  if (value === 'SCHEDULED') return 'Scheduled';
  return value;
}

/** Humanise a journal / worker state like `IN_FLIGHT`. */
export function humaniseState(state: string | undefined | null): string {
  if (!state) return '—';
  return STATE_LABELS[state]
    ?? state.toLowerCase().split(/[_\s]+/).filter(Boolean)
      .map((w) => w.charAt(0).toUpperCase() + w.slice(1)).join(' ');
}

/** Translate a Quartz-style cron expression into plain English.
 *  Keeps the raw expression as a tooltip for operators who need the
 *  exact syntax. Supports the common patterns we actually ship --
 *  anything weirder falls back to "custom schedule". */
export function describeCron(expr: string | undefined | null): string {
  if (!expr) return 'Not scheduled';
  const parts = expr.trim().split(/\s+/);
  // Quartz: seconds minutes hours day-of-month month day-of-week [year]
  if (parts.length < 6) return 'Custom schedule';
  const [sec, min, hr, dom, mon, dow] = parts;
  // Every N minutes:  "0 */5 * * * ?"
  const everyMinMatch = min.match(/^\*\/(\d+)$/);
  if (sec === '0' && everyMinMatch && hr === '*' && dom === '*' && mon === '*' && (dow === '?' || dow === '*')) {
    const n = Number(everyMinMatch[1]);
    return n === 1 ? 'Every minute' : `Every ${n} minutes`;
  }
  // Every N hours:  "0 0 */2 * * ?"
  const everyHourMatch = hr.match(/^\*\/(\d+)$/);
  if (sec === '0' && min === '0' && everyHourMatch && dom === '*' && mon === '*' && (dow === '?' || dow === '*')) {
    const n = Number(everyHourMatch[1]);
    return n === 1 ? 'Every hour' : `Every ${n} hours`;
  }
  // Every day at HH:MM:  "0 30 2 * * ?"
  if (sec === '0' && /^\d+$/.test(min) && /^\d+$/.test(hr) && dom === '*' && mon === '*' && (dow === '?' || dow === '*')) {
    return `Daily at ${hr.padStart(2, '0')}:${min.padStart(2, '0')}`;
  }
  return 'Custom schedule';
}

/** Map a Quartz job name to the sub-screens where its payload lives,
 *  so an operator inspecting a run can jump straight to the data it
 *  processed instead of hunting through the sidebar. Shared between
 *  the Sync History drawer and anywhere else that drills into a run. */
export function relatedLinksForJob(jobName: string): ReadonlyArray<readonly [string, string, string]> {
  const name = (jobName ?? '').toUpperCase();
  if (name.includes('METADATA')) {
    return [
      ['Metadata catalogue', '/dhis2/metadata', 'Locally synced resources downloaded from Central DHIS2.'],
      ['Metadata changes', '/dhis2/metadata-drift', 'Compare local metadata with Central DHIS2.'],
    ] as const;
  }
  if (name.includes('JOURNAL') || name.includes('DRAIN') || name.includes('PUSH')) {
    return [
      ['Sync queue', '/data/queue', 'Local records queued for Central DHIS2.'],
      ['Needs review', '/conflicts', 'Records requiring an administrator decision.'],
    ] as const;
  }
  if (name.includes('REFERRAL')) {
    return [
      ['Referral inbox', '/referral/inbox', 'Inbound referrals pulled from central.'],
    ] as const;
  }
  return [] as const;
}
