/**
 * Single-source navigation registry.
 *
 * Organized around the core DER proposal modules, with ≤ 5 visible tabs
 * per module and all primary features (Aggregate, Events, Tracker,
 * Sync Queue, Conflicts & Review, Program Rules, Backups & Restore,
 * Audit Log) directly reachable in one click:
 *   1. Home               — site status at a glance
 *   2. Workflows          — partial-workflow assembly & stage handoff
 *   3. Local Data         — Aggregate, Events, Tracker & Drafts
 *   4. Sync & Outbox      — Sync overview, queue, history & policy
 *   5. Conflicts & Review — conflict-aware human resolution
 *   6. Devices & Peers    — enrolled devices, peer exchange & LAN mesh
 *   7. Central DHIS2      — connection, metadata, program rules & compat
 *   8. Settings & System  — health, users, backups & restore, audit, settings
 *
 * `status`:
 *   - 'implemented' — visible in the module's SectionTabs strip.
 *   - 'capability-gap' — spec'd but not wired yet (shown greyed).
 *   - 'contextual' — hidden from primary tabs; reachable via in-page
 *     links, Settings → Advanced & system tools, or direct URL bookmarks.
 */

export type ScreenStatus = 'implemented' | 'capability-gap' | 'contextual';

export type TabIconId =
  | 'overview' | 'metadata' | 'data-queue' | 'attention' | 'worker'
  | 'schedule' | 'history' | 'settings' | 'drift' | 'health'
  | 'storage' | 'diagnostics' | 'analytics' | 'evaluation'
  | 'audit' | 'backup' | 'restore' | 'recovery'
  | 'wifi' | 'access-point' | 'ethernet' | 'firewall' | 'peer' | 'tei' | 'activity' | 'route'
  | 'aggregate' | 'event' | 'edit' | 'referral' | 'cog'
  | 'laptop' | 'tablet';

export interface NavItem {
  readonly id: string;
  readonly label: string;
  readonly to: string;
  readonly status: ScreenStatus;
  readonly tabIcon?: TabIconId;
  readonly crumb?: string;
}

export type IconId =
  | 'grid' | 'plug' | 'sync' | 'workflow'
  | 'database' | 'users' | 'device' | 'chart'
  | 'shield' | 'cog' | 'wifi';

export interface NavGroup {
  readonly id: string;
  readonly label: string;
  readonly primaryId: string;
  readonly icon: IconId;
  readonly items: readonly NavItem[];
}

export const NAV_GROUPS: readonly NavGroup[] = [
  /* 1. Home — site status at a glance. */
  {
    id: 'home',
    label: 'Home',
    primaryId: 'home',
    icon: 'grid',
    items: [
      { id: 'home', label: 'Home', to: '/', status: 'implemented' },
      { id: 'admin-tasks', label: 'Admin tasks', to: '/admin-tasks', status: 'contextual' },
      { id: 'system-info', label: 'System info', to: '/system/information', status: 'contextual' },
    ],
  },

  /* 2. Workflows — partial-workflow assembly, stage handoff & DHIS2 compilation. */
  {
    id: 'workflows',
    label: 'Workflows',
    primaryId: 'workflow-activity',
    icon: 'workflow',
    items: [
      { id: 'workflow-activity',   label: 'Overview',      to: '/workflows',               status: 'implemented', tabIcon: 'overview' },
      { id: 'queue',               label: 'Working lists', to: '/workflows/queue',         status: 'implemented', tabIcon: 'data-queue' },
      { id: 'workflows-manage',    label: 'Templates',     to: '/workflows/manage',        status: 'implemented', tabIcon: 'metadata' },
      { id: 'workflow-monitoring', label: 'Monitoring',    to: '/workflows/monitoring',    status: 'implemented', tabIcon: 'analytics' },
      { id: 'peer-exchange',       label: 'Peer handoff',  to: '/workflows/peer-exchange', status: 'implemented', tabIcon: 'peer' },
      /* Contextual drills. */
      { id: 'runs',                label: 'All runs',      to: '/workflows/runs',          status: 'contextual', tabIcon: 'activity' },
      { id: 'approvals',           label: 'Approvals',     to: '/approvals',               status: 'contextual', tabIcon: 'attention' },
      { id: 'peers',               label: 'Peers',         to: '/workflows/peers',         status: 'contextual' },
      { id: 'import-inbox',        label: 'Import inbox',  to: '/workflows/import-inbox',  status: 'contextual' },
      { id: 'assignments',         label: 'Assignments',   to: '/workflows/assignments',   status: 'contextual' },
    ],
  },

  /* 3. Local Data — Aggregate, Events, Tracker & Drafts. */
  {
    id: 'data',
    label: 'Local Data',
    primaryId: 'data-overview',
    icon: 'database',
    items: [
      { id: 'data-overview', label: 'Overview',  to: '/data',           status: 'implemented', tabIcon: 'overview' },
      { id: 'aggregate',     label: 'Aggregate', to: '/data/aggregate', status: 'implemented', tabIcon: 'aggregate' },
      { id: 'events',        label: 'Events',    to: '/data/events',    status: 'implemented', tabIcon: 'event' },
      { id: 'tracker',       label: 'Tracker',   to: '/data/tracker',   status: 'implemented', tabIcon: 'tei' },
      { id: 'drafts',        label: 'Drafts',    to: '/data/drafts',    status: 'implemented', tabIcon: 'edit' },
      /* Contextual data drills. */
      { id: 'maintenance',      label: 'Maintenance',      to: '/data/maintenance', status: 'contextual', tabIcon: 'cog' },
      { id: 'referral-inbox',   label: 'Referrals',        to: '/referral/inbox',   status: 'contextual', tabIcon: 'referral' },
      { id: 'referral-history', label: 'Referral history', to: '/referral/history', status: 'contextual', tabIcon: 'history' },
    ],
  },

  /* 4. DER Analytics — local-only DHIS2-compatible analytics engine & settings. */
  {
    id: 'analytics',
    label: 'DER Analytics',
    primaryId: 'analytics-overview',
    icon: 'chart',
    items: [
      { id: 'analytics-overview', label: 'Processed data',       to: '/analytics',          status: 'implemented', tabIcon: 'analytics' },
      { id: 'analytics-metrics',  label: 'Metrics & indicators', to: '/analytics/metrics',  status: 'implemented', tabIcon: 'metadata' },
      { id: 'analytics-settings', label: 'Settings',             to: '/analytics/settings', status: 'implemented', tabIcon: 'settings' },
    ],
  },

  /* 5. Sync & Outbox — durable sync journal, queue, history & policy. */
  {
    id: 'sync',
    label: 'Sync & Outbox',
    primaryId: 'sync-overview',
    icon: 'sync',
    items: [
      { id: 'sync-overview', label: 'Overview',          to: '/sync',         status: 'implemented', tabIcon: 'overview' },
      { id: 'data-queue',    label: 'Sync queue',        to: '/data/queue',   status: 'implemented', tabIcon: 'data-queue' },
      { id: 'sync-history',  label: 'Sync history',      to: '/sync/history', status: 'implemented', tabIcon: 'history' },
      { id: 'sync-policy',   label: 'Policy & schedule', to: '/sync/policy',  status: 'implemented', tabIcon: 'settings' },
      /* Contextual sync drills. */
      { id: 'sync-worker',   label: 'Worker',   to: '/sync/worker',   status: 'contextual', tabIcon: 'worker' },
      { id: 'sync-schedule', label: 'Schedule', to: '/sync/schedule', status: 'contextual', tabIcon: 'schedule' },
      { id: 'sync-settings', label: 'Settings', to: '/sync/settings', status: 'contextual' },
    ],
  },

  /* 6. Conflicts & Review — standalone conflict detection, resolution & policy module. */
  {
    id: 'conflicts',
    label: 'Conflicts & Review',
    primaryId: 'sync-attention',
    icon: 'shield',
    items: [
      { id: 'sync-attention',   label: 'Needs review',      to: '/conflicts',         status: 'implemented', tabIcon: 'attention' },
      { id: 'conflict-history', label: 'Resolved & synced', to: '/conflicts/history', status: 'implemented', tabIcon: 'history' },
      { id: 'conflict-policy',  label: 'Resolution policy', to: '/conflicts/policy',  status: 'implemented', tabIcon: 'settings' },
    ],
  },

  /* 7. Devices & Peers — enrolled devices, peer exchange & LAN mesh. */
  {
    id: 'devices',
    label: 'Devices & Peers',
    primaryId: 'devices',
    icon: 'device',
    items: [
      { id: 'devices',          label: 'Devices',       to: '/devices',                  status: 'implemented', tabIcon: 'tablet' },
      { id: 'workflow-sharing', label: 'Peer exchange', to: '/network/workflow-sharing', status: 'implemented', tabIcon: 'peer' },
      { id: 'network-mesh',     label: 'Network map',   to: '/network/mesh',             status: 'implemented', tabIcon: 'route' },
      /* Advanced / OS networking drills — reachable via Settings → Advanced tools. */
      { id: 'network-peers',       label: 'Peers',               to: '/network/peers',       status: 'contextual', tabIcon: 'peer' },
      { id: 'network-ap',          label: 'Access point',        to: '/network/access-point', status: 'contextual', tabIcon: 'access-point' },
      { id: 'network-interfaces',  label: 'Interfaces',          to: '/network/interfaces',  status: 'contextual', tabIcon: 'ethernet' },
      { id: 'network-messaging',   label: 'Device messaging',    to: '/network/messaging',   status: 'contextual', tabIcon: 'activity' },
      { id: 'network-security',    label: 'Network security',    to: '/network/security',    status: 'contextual', tabIcon: 'firewall' },
      { id: 'network-diagnostics', label: 'Network diagnostics', to: '/network/diagnostics', status: 'contextual', tabIcon: 'diagnostics' },
      { id: 'network-overview',    label: 'Network overview',    to: '/network',             status: 'contextual' },
      { id: 'network-settings',    label: 'Network settings',    to: '/network/settings',    status: 'contextual' },
      { id: 'enrolment',           label: 'Device enrolment',    to: '/devices/enrolment',   status: 'contextual' },
      { id: 'device-diag',         label: 'Device diagnostics',  to: '/devices/diagnostics', status: 'contextual' },
      { id: 'ownership',           label: 'Ownership',           to: '/devices/ownership',   status: 'contextual' },
      { id: 'connections',         label: 'Connections',         to: '/devices/connections', status: 'contextual' },
    ],
  },

  /* 8. Central DHIS2 — connection, org unit, metadata & compatibility. */
  {
    id: 'dhis2',
    label: 'Central DHIS2',
    primaryId: 'dhis2-overview',
    icon: 'plug',
    items: [
      { id: 'dhis2-overview',  label: 'Connection',        to: '/dhis2',                   status: 'implemented', tabIcon: 'overview' },
      { id: 'ou-binding',      label: 'Organisation unit', to: '/dhis2/organisation-unit', status: 'implemented', tabIcon: 'health' },
      { id: 'metadata-mirror', label: 'Metadata',          to: '/dhis2/metadata',          status: 'implemented', tabIcon: 'metadata' },
      { id: 'compat',          label: 'Compatibility',     to: '/dhis2/compat',            status: 'implemented', tabIcon: 'diagnostics' },
      /* Contextual metadata & schema drills (Rules & Validation live inside Metadata). */
      { id: 'program-rules',      label: 'Program rules',        to: '/dhis2/program-rules',      status: 'contextual', tabIcon: 'cog' },
      { id: 'metadata-snapshots', label: 'Snapshots',            to: '/metadata/snapshots',       status: 'contextual' },
      { id: 'drift',              label: 'Metadata changes',     to: '/dhis2/metadata-drift',     status: 'contextual', tabIcon: 'drift' },
      { id: 'metadata-sync',      label: 'Metadata sync',        to: '/dhis2/metadata-sync',      status: 'contextual' },
      { id: 'central-conn',       label: 'Connection',           to: '/dhis2/connection',         status: 'contextual' },
      { id: 'rel-type-aliases',   label: 'Relationship aliases', to: '/dhis2/relationship-types', status: 'contextual', tabIcon: 'metadata' },
      { id: 'composite-kinds',    label: 'Composite kinds',      to: '/dhis2/composite-kinds',    status: 'contextual', tabIcon: 'metadata' },
    ],
  },

  /* 9. System Settings — health, users, roles, apps, backups, audit & settings. */
  {
    id: 'system',
    label: 'System Settings',
    primaryId: 'health',
    icon: 'cog',
    items: [
      { id: 'health',      label: 'Health',   to: '/monitoring/health',  status: 'implemented', tabIcon: 'health' },
      { id: 'users',       label: 'Users',    to: '/provisioning/users', status: 'implemented', tabIcon: 'laptop' },
      { id: 'roles',       label: 'Roles',    to: '/access/roles',       status: 'implemented', tabIcon: 'worker' },
      { id: 'apps',        label: 'Apps',     to: '/apps',               status: 'implemented', crumb: 'Apps' },
      { id: 'backup',      label: 'Backups',  to: '/backup',             status: 'implemented', tabIcon: 'backup' },
      { id: 'audit-trail', label: 'Audit',    to: '/audit/trail',        status: 'implemented', tabIcon: 'audit' },
      { id: 'settings',    label: 'Settings', to: '/settings',           status: 'implemented', tabIcon: 'settings' },
      /* Contextual access, audit, backup & advanced/lab tools. */
      { id: 'users-new',        label: 'Add user',           to: '/provisioning/users/new', status: 'contextual' },
      { id: 'authorities',      label: 'Authorities',        to: '/access/authorities',     status: 'contextual', tabIcon: 'audit' },
      { id: 'mappings',         label: 'DHIS2 mappings',     to: '/access/mappings',        status: 'contextual' },
      { id: 'sessions',         label: 'Sessions',           to: '/access/sessions',        status: 'contextual' },
      { id: 'credentials',      label: 'Credentials',        to: '/access/credentials',     status: 'contextual' },
      { id: 'restore',          label: 'Restore',            to: '/restore',                status: 'contextual', tabIcon: 'restore' },
      { id: 'recovery',         label: 'Recovery',           to: '/recovery',               status: 'contextual', tabIcon: 'recovery' },
      { id: 'audit-verify',     label: 'Audit verification', to: '/audit/verify',           status: 'contextual', tabIcon: 'diagnostics' },
      { id: 'security-events',  label: 'Security events',    to: '/audit/events',           status: 'contextual', tabIcon: 'attention' },
      { id: 'diagnostics',      label: 'Diagnostics',        to: '/diagnostics',            status: 'contextual', tabIcon: 'diagnostics' },
      { id: 'compliance',       label: 'Compliance',         to: '/compliance',             status: 'contextual', tabIcon: 'audit' },
      { id: 'metrics',          label: 'System metrics',     to: '/monitoring/metrics',     status: 'contextual', tabIcon: 'analytics' },
      { id: 'storage',          label: 'Storage',            to: '/monitoring/storage',     status: 'contextual', tabIcon: 'storage' },
      { id: 'hardware',         label: 'Host hardware',      to: '/system/hardware',        status: 'contextual', tabIcon: 'storage' },
      { id: 'metrics-operators', label: 'Capture operators', to: '/admin/metrics/operators', status: 'contextual', tabIcon: 'activity' },
      { id: 'reldiag',          label: 'Tracker diagnostics', to: '/diagnostics/relationships', status: 'contextual', tabIcon: 'diagnostics' },
      { id: 'system-apps',      label: 'Installed apps',     to: '/system/apps',            status: 'contextual' },
      { id: 'evaluation',       label: 'Evaluation',         to: '/evaluation',             status: 'contextual' },
      { id: 'testing',          label: 'Testing',            to: '/testing',                status: 'contextual' },
      { id: 'packaging',        label: 'Packaging',          to: '/packaging',              status: 'contextual' },
      { id: 'provisioning',     label: 'Provisioning',       to: '/setup',                  status: 'contextual' },
      { id: 'releases',         label: 'Releases',           to: '/settings/releases',      status: 'contextual' },
      { id: 'network',          label: 'Networking',         to: '/settings/network',       status: 'contextual' },
      { id: 'login-appearance', label: 'Login page',         to: '/settings/login',         status: 'contextual' },
    ],
  },
];

/** Pure helper — find the group a route belongs to. Returns null if none. */
export function groupForRoute(pathname: string): NavGroup | null {
  let best: { grp: NavGroup; len: number; contextual: boolean } | null = null;
  for (const grp of NAV_GROUPS) {
    for (const item of grp.items) {
      const ctx = item.status === 'contextual';
      const hit = item.to === '/' && pathname === '/'
        ? { len: 1 }
        : item.to !== '/'
            && (pathname === item.to
                || pathname.startsWith(item.to + '/'))
          ? { len: item.to.length }
          : null;
      if (!hit) continue;
      if (!best
          || hit.len > best.len
          || (hit.len === best.len && best.contextual && !ctx)) {
        best = { grp, len: hit.len, contextual: ctx };
      }
    }
  }
  return best?.grp ?? null;
}

/** Pure helper — find the group that a nav item id belongs to. */
export function groupForItemId(id: string): NavGroup | null {
  for (const grp of NAV_GROUPS) {
    if (grp.items.some((it) => it.id === id)) return grp;
  }
  return null;
}
