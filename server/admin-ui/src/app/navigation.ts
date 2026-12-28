/**
 * Single-source navigation registry for the DER Server Admin UI.
 *
 * Consolidated around 6 clear, role-oriented Edge Administration domains
 * (<= 5 visible tabs per group, zero stacked third-level tab bars):
 *   1. Overview            — site health, setup checklist & action center
 *   2. Data & Workflows    — Local Data, Workflows, Drafts & Analytics
 *   3. Sync & Conflicts    — Sync Status, Sync Queue, Needs Review & History
 *   4. Devices & Network   — Devices, Network & Wi-Fi, Peer Exchange & Map
 *   5. Central DHIS2       — Connection, Facility, Metadata & Compatibility
 *   6. Administration      — Users & Roles, Apps, Backups, Audit Log & Settings
 *
 * Every contextual sub-screen remains reachable via in-page actions,
 * breadcrumbs, AND the global Command Palette (⌘K / Ctrl+K).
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
  /** Short plain-language hint surfaced in the Command Palette (⌘K). */
  readonly description?: string;
  /** Extra search terms for the Command Palette. */
  readonly keywords?: readonly string[];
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
  /* 1. Overview — site status, setup checklist & what needs attention right now. */
  {
    id: 'home',
    label: 'Overview',
    primaryId: 'home',
    icon: 'grid',
    items: [
      {
        id: 'home',
        label: 'Overview',
        to: '/',
        status: 'implemented',
        description: 'Facility health, sync readiness, and items needing attention',
        keywords: ['home', 'dashboard', 'status'],
      },
      {
        id: 'admin-tasks',
        label: 'Admin tasks',
        to: '/admin-tasks',
        status: 'contextual',
        description: 'Manual maintenance jobs and quick operational tasks',
      },
      {
        id: 'system-info',
        label: 'System information',
        to: '/system/information',
        status: 'contextual',
        description: 'Server version, uptime, database, and runtime environment',
      },
    ],
  },

  /* 2. Data & Workflows — locally captured DHIS2 data, workflows & analytics. */
  {
    id: 'data',
    label: 'Data & Workflows',
    primaryId: 'data-overview',
    icon: 'database',
    items: [
      {
        id: 'data-overview',
        label: 'Local Data',
        to: '/data',
        status: 'implemented',
        tabIcon: 'overview',
        description: 'Browse Aggregate, Event, and Tracker records stored on this DER server',
      },
      {
        id: 'workflow-activity',
        label: 'Workflows',
        to: '/workflows',
        status: 'implemented',
        tabIcon: 'activity',
        description: 'Multi-user capture workflows, stage handoff, and active runs',
      },
      {
        id: 'drafts',
        label: 'Drafts',
        to: '/data/drafts',
        status: 'implemented',
        tabIcon: 'edit',
        description: 'In-progress local forms saved before submission',
      },
      {
        id: 'analytics-overview',
        label: 'Analytics',
        to: '/analytics',
        status: 'implemented',
        tabIcon: 'analytics',
        description: 'Local DHIS2-compatible analytics tables, indicators, and settings',
      },
      /* Contextual data, workflow & analytics sub-views. */
      { id: 'aggregate',          label: 'Aggregate data',      to: '/data/aggregate',        status: 'contextual', tabIcon: 'aggregate', description: 'Monthly/periodic dataset values stored locally' },
      { id: 'events',             label: 'Event data',          to: '/data/events',           status: 'contextual', tabIcon: 'event',     description: 'Single-event program records captured locally' },
      { id: 'tracker',            label: 'Tracker data',        to: '/data/tracker',          status: 'contextual', tabIcon: 'tei',       description: 'Tracked individuals, enrolments, and follow-up visits', keywords: ['tei', 'patients'] },
      { id: 'maintenance',        label: 'Data maintenance',    to: '/data/maintenance',      status: 'contextual', tabIcon: 'cog',       description: 'Clean up aged synced records and local database storage' },
      { id: 'referral-inbox',     label: 'Referrals',           to: '/referral/inbox',        status: 'contextual', tabIcon: 'referral',  description: 'Incoming patient referrals from neighbouring facilities' },
      { id: 'referral-history',   label: 'Referral history',    to: '/referral/history',      status: 'contextual', tabIcon: 'history',   description: 'Completed and dismissed facility referrals' },
      { id: 'queue',              label: 'Workflow working lists', to: '/workflows/queue',    status: 'contextual', tabIcon: 'data-queue', description: 'Steps ready or waiting for capture across devices' },
      { id: 'workflows-manage',   label: 'Workflow templates',  to: '/workflows/manage',      status: 'contextual', tabIcon: 'metadata',  description: 'Create and edit facility workflow templates' },
      { id: 'workflow-monitoring', label: 'Workflow monitoring', to: '/workflows/monitoring', status: 'contextual', tabIcon: 'analytics', description: 'Live status of multi-step workflow runs' },
      { id: 'peer-exchange',      label: 'Workflow handoff',    to: '/workflows/peer-exchange', status: 'contextual', tabIcon: 'peer',    description: 'Share workflow definitions and stage handoffs between peers' },
      { id: 'runs',               label: 'All workflow runs',   to: '/workflows/runs',        status: 'contextual', tabIcon: 'activity' },
      { id: 'approvals',          label: 'Pending approvals',   to: '/approvals',             status: 'contextual', tabIcon: 'attention', description: 'Submitted records awaiting supervisor sign-off' },
      { id: 'peers',              label: 'Workflow peers',      to: '/workflows/peers',       status: 'contextual' },
      { id: 'import-inbox',       label: 'Import inbox',        to: '/workflows/import-inbox', status: 'contextual' },
      { id: 'assignments',        label: 'Step assignments',    to: '/workflows/assignments', status: 'contextual' },
      { id: 'analytics-metrics',  label: 'Analytics metrics',   to: '/analytics/metrics',     status: 'contextual', tabIcon: 'metadata' },
      { id: 'analytics-settings', label: 'Analytics settings',  to: '/analytics/settings',    status: 'contextual', tabIcon: 'settings' },
    ],
  },

  /* 3. Sync & Conflicts — synchronisation pipeline, queue, conflict review & history. */
  {
    id: 'sync',
    label: 'Sync & Conflicts',
    primaryId: 'sync-overview',
    icon: 'sync',
    items: [
      {
        id: 'sync-overview',
        label: 'Sync Status',
        to: '/sync',
        status: 'implemented',
        tabIcon: 'overview',
        description: 'Trigger metadata/data sync and check outbound & inbound pipelines',
      },
      {
        id: 'data-queue',
        label: 'Sync Queue',
        to: '/data/queue',
        status: 'implemented',
        tabIcon: 'data-queue',
        description: 'Records waiting to be sent to Central DHIS2',
        keywords: ['outbox', 'pending', 'journal'],
      },
      {
        id: 'sync-attention',
        label: 'Needs Review',
        to: '/conflicts',
        status: 'implemented',
        tabIcon: 'attention',
        description: 'Resolve sync conflicts and Central DHIS2 rejections',
        keywords: ['conflicts', 'rejections', 'attention'],
      },
      {
        id: 'sync-history',
        label: 'History',
        to: '/sync/history',
        status: 'implemented',
        tabIcon: 'history',
        description: 'Past synchronisation runs and outcomes',
        keywords: ['jobs', 'runs'],
      },
      /* Contextual sync & conflict policy drills. */
      { id: 'sync-policy',      label: 'Sync policy & schedule', to: '/sync/policy',      status: 'contextual', tabIcon: 'settings', description: 'Configure automatic sync schedules and per-type rules' },
      { id: 'sync-worker',      label: 'Sync service',           to: '/sync/worker',      status: 'contextual', tabIcon: 'worker',   description: 'Pause, resume, or tune the background sync service' },
      { id: 'sync-schedule',    label: 'Sync schedule',          to: '/sync/schedule',    status: 'contextual', tabIcon: 'schedule' },
      { id: 'sync-settings',    label: 'Sync settings',          to: '/sync/settings',    status: 'contextual' },
      { id: 'conflict-history', label: 'Resolved conflicts',     to: '/conflicts/history', status: 'contextual', tabIcon: 'history', description: 'Previously resolved sync conflicts' },
      { id: 'conflict-policy',  label: 'Conflict policy',        to: '/conflicts/policy', status: 'contextual', tabIcon: 'settings', description: 'Default rules for handling competing edits' },
    ],
  },

  /* 4. Devices & Network — enrolled devices, site Wi-Fi, peer exchange & map. */
  {
    id: 'devices',
    label: 'Devices & Network',
    primaryId: 'devices',
    icon: 'device',
    items: [
      {
        id: 'devices',
        label: 'Devices',
        to: '/devices',
        status: 'implemented',
        tabIcon: 'tablet',
        description: 'Approve, suspend, revoke, or unlock capture tablets and phones',
        keywords: ['tablets', 'phones', 'fleet', 'approval'],
      },
      {
        id: 'network-overview',
        label: 'Network & Wi-Fi',
        to: '/network',
        status: 'implemented',
        tabIcon: 'wifi',
        description: 'Facility Wi-Fi access point, network interfaces, and firewall',
        keywords: ['wifi', 'ap', 'lan', 'firewall'],
      },
      {
        id: 'workflow-sharing',
        label: 'Peer Exchange',
        to: '/network/workflow-sharing',
        status: 'implemented',
        tabIcon: 'peer',
        description: 'Exchange data and workflows directly with neighbouring DER servers',
      },
      {
        id: 'network-mesh',
        label: 'Network Map',
        to: '/network/mesh',
        status: 'implemented',
        tabIcon: 'route',
        description: 'Visual map of connected devices, DER server, and Central DHIS2',
        keywords: ['topology', 'mesh'],
      },
      /* Contextual device & OS network drills. */
      { id: 'network-peers',       label: 'Peer servers',        to: '/network/peers',        status: 'contextual', tabIcon: 'peer',         description: 'Configure peer DER servers for clinic-to-clinic sync' },
      { id: 'network-ap',          label: 'Wi-Fi access point',  to: '/network/access-point', status: 'contextual', tabIcon: 'access-point', description: 'Manage local facility hotspot SSID and clients' },
      { id: 'network-interfaces',  label: 'Network interfaces',  to: '/network/interfaces',   status: 'contextual', tabIcon: 'ethernet' },
      { id: 'network-messaging',   label: 'Device messaging',    to: '/network/messaging',    status: 'contextual', tabIcon: 'activity',     description: 'Inspect device-to-device offline messaging channels' },
      { id: 'network-security',    label: 'Network security',    to: '/network/security',     status: 'contextual', tabIcon: 'firewall' },
      { id: 'network-diagnostics', label: 'Network diagnostics', to: '/network/diagnostics',  status: 'contextual', tabIcon: 'diagnostics' },
      { id: 'network-settings',    label: 'Network settings',    to: '/network/settings',     status: 'contextual' },
      { id: 'enrolment',           label: 'Enrol a device',      to: '/devices/enrolment',    status: 'contextual', description: 'Generate QR code or token to pair a new handheld device' },
      { id: 'device-diag',         label: 'Device diagnostics',  to: '/devices/diagnostics',  status: 'contextual' },
      { id: 'ownership',           label: 'Device ownership',    to: '/devices/ownership',    status: 'contextual' },
      { id: 'connections',         label: 'Active connections',  to: '/devices/connections',  status: 'contextual' },
    ],
  },

  /* 5. Central DHIS2 — connection, facility binding, metadata & compatibility. */
  {
    id: 'dhis2',
    label: 'Central DHIS2',
    primaryId: 'dhis2-overview',
    icon: 'plug',
    items: [
      {
        id: 'dhis2-overview',
        label: 'Connection',
        to: '/dhis2',
        status: 'implemented',
        tabIcon: 'overview',
        description: 'Central DHIS2 server URL, credentials, and connection test',
        keywords: ['central', 'url', 'token', 'pat'],
      },
      {
        id: 'ou-binding',
        label: 'Facility',
        to: '/dhis2/organisation-unit',
        status: 'implemented',
        tabIcon: 'health',
        description: 'Bind this DER server to a specific DHIS2 facility / organisation unit',
        keywords: ['organisation unit', 'org unit', 'binding', 'ou'],
      },
      {
        id: 'metadata-mirror',
        label: 'Metadata',
        to: '/dhis2/metadata',
        status: 'implemented',
        tabIcon: 'metadata',
        description: 'Locally synced DHIS2 datasets, programs, and option sets',
      },
      {
        id: 'compat',
        label: 'Compatibility',
        to: '/dhis2/compat',
        status: 'implemented',
        tabIcon: 'diagnostics',
        description: 'Verify DHIS2 version compatibility and API support',
      },
      /* Contextual metadata & schema drills. */
      { id: 'program-rules',      label: 'Program rules',        to: '/dhis2/program-rules',      status: 'contextual', tabIcon: 'cog',      description: 'Inspect synced DHIS2 program validation and skip logic' },
      { id: 'metadata-snapshots', label: 'Metadata snapshots',   to: '/metadata/snapshots',       status: 'contextual', description: 'Compare point-in-time metadata downloads' },
      { id: 'drift',              label: 'Metadata changes',     to: '/dhis2/metadata-drift',     status: 'contextual', tabIcon: 'drift',    description: 'Check for metadata changes between local DER and Central DHIS2', keywords: ['drift'] },
      { id: 'metadata-sync',      label: 'Pull metadata',        to: '/dhis2/metadata-sync',      status: 'contextual', description: 'Download fresh metadata from Central DHIS2' },
      { id: 'central-conn',       label: 'Central connection',   to: '/dhis2/connection',         status: 'contextual' },
      { id: 'rel-type-aliases',   label: 'Relationship aliases', to: '/dhis2/relationship-types', status: 'contextual', tabIcon: 'metadata' },
      { id: 'composite-kinds',    label: 'Composite kinds',      to: '/dhis2/composite-kinds',    status: 'contextual', tabIcon: 'metadata' },
    ],
  },

  /* 6. Administration — users & roles, apps, backups, audit log & settings (<= 5 tabs). */
  {
    id: 'system',
    label: 'Administration',
    primaryId: 'users',
    icon: 'cog',
    items: [
      {
        id: 'users',
        label: 'Users & Roles',
        to: '/provisioning/users',
        status: 'implemented',
        tabIcon: 'laptop',
        description: 'Manage facility staff accounts, DHIS2 user mappings, and roles',
      },
      {
        id: 'apps',
        label: 'Apps',
        to: '/apps',
        status: 'implemented',
        crumb: 'Apps',
        description: 'Install and manage signed DER and DHIS2 capture apps',
      },
      {
        id: 'backup',
        label: 'Backups',
        to: '/backup',
        status: 'implemented',
        tabIcon: 'backup',
        description: 'Create, download, verify, and restore local backups',
      },
      {
        id: 'audit-trail',
        label: 'Audit Log',
        to: '/audit/trail',
        status: 'implemented',
        tabIcon: 'audit',
        description: 'Tamper-evident history of security and data actions',
      },
      {
        id: 'settings',
        label: 'Settings',
        to: '/settings',
        status: 'implemented',
        tabIcon: 'settings',
        description: 'Facility configuration, schedules, system health, and branding',
      },
      /* Contextual administration, health & advanced tools. */
      { id: 'health',            label: 'System health',      to: '/monitoring/health',        status: 'contextual', tabIcon: 'health',      description: 'Service liveness, database status, and memory usage' },
      { id: 'roles',             label: 'Roles',              to: '/access/roles',             status: 'contextual', tabIcon: 'worker',      description: 'Configure custom DER administrator and operator roles' },
      { id: 'users-new',         label: 'Add user',           to: '/provisioning/users/new',   status: 'contextual', description: 'Create a new local staff account' },
      { id: 'authorities',       label: 'Permissions',        to: '/access/authorities',       status: 'contextual', tabIcon: 'audit',       keywords: ['authorities'] },
      { id: 'mappings',          label: 'DHIS2 user mappings', to: '/access/mappings',         status: 'contextual' },
      { id: 'sessions',          label: 'Active sessions',    to: '/access/sessions',          status: 'contextual' },
      { id: 'credentials',       label: 'Credentials',        to: '/access/credentials',       status: 'contextual' },
      { id: 'restore',           label: 'Restore backup',     to: '/restore',                  status: 'contextual', tabIcon: 'restore',     description: 'Restore DER data from a saved backup archive' },
      { id: 'recovery',          label: 'Recovery tools',     to: '/recovery',                 status: 'contextual', tabIcon: 'recovery',    description: 'Emergency metadata resync and recovery actions' },
      { id: 'audit-verify',      label: 'Verify audit log',   to: '/audit/verify',             status: 'contextual', tabIcon: 'diagnostics', description: 'Check tamper-evident integrity of the audit log' },
      { id: 'security-events',   label: 'Security events',    to: '/audit/events',             status: 'contextual', tabIcon: 'attention' },
      { id: 'diagnostics',       label: 'Diagnostics & support', to: '/diagnostics',           status: 'contextual', tabIcon: 'diagnostics', description: 'Runtime health check and support bundle export' },
      { id: 'compliance',        label: 'Compliance & retention', to: '/compliance',           status: 'contextual', tabIcon: 'audit',       description: 'Data retention and erasure governance' },
      { id: 'metrics',           label: 'System metrics',     to: '/monitoring/metrics',       status: 'contextual', tabIcon: 'analytics' },
      { id: 'storage',           label: 'Storage usage',      to: '/monitoring/storage',       status: 'contextual', tabIcon: 'storage',     description: 'Disk and PostgreSQL database space usage' },
      { id: 'hardware',          label: 'Host hardware',      to: '/system/hardware',          status: 'contextual', tabIcon: 'storage',     description: 'Edge appliance CPU, memory, thermals, and disk info' },
      { id: 'metrics-operators', label: 'Capture operators',  to: '/admin/metrics/operators',  status: 'contextual', tabIcon: 'activity' },
      { id: 'reldiag',           label: 'Tracker diagnostics', to: '/diagnostics/relationships', status: 'contextual', tabIcon: 'diagnostics' },
      { id: 'system-apps',       label: 'Installed apps (legacy)', to: '/system/apps',         status: 'contextual' },
      { id: 'evaluation',        label: 'Evaluation reports', to: '/evaluation',               status: 'contextual' },
      { id: 'testing',           label: 'QA testing',         to: '/testing',                  status: 'contextual' },
      { id: 'packaging',         label: 'Packaging & kits',   to: '/packaging',                status: 'contextual' },
      { id: 'provisioning',      label: 'Initial setup',      to: '/setup',                    status: 'contextual' },
      { id: 'releases',          label: 'Releases & updates', to: '/settings/releases',        status: 'contextual' },
      { id: 'network',           label: 'Networking config',  to: '/settings/network',         status: 'contextual' },
      { id: 'login-appearance',  label: 'Login page branding', to: '/settings/login',          status: 'contextual', description: 'Customize facility title, logo, and sign-in background' },
    ],
  },
];

export interface CommandEntry {
  readonly id: string;
  readonly label: string;
  readonly groupLabel: string;
  readonly to: string;
  readonly description: string;
  readonly searchText: string;
  readonly primary: boolean;
}

/** Flat, deduplicated list of navigable screens for the ⌘K Command Palette. */
export const COMMAND_PALETTE_ENTRIES: readonly CommandEntry[] = (() => {
  const seen = new Set<string>();
  const out: CommandEntry[] = [];
  for (const grp of NAV_GROUPS) {
    for (const it of grp.items) {
      if (seen.has(it.to) || it.to === '/dhis2/connection') continue;
      seen.add(it.to);
      const description = it.description ?? `${grp.label} · ${it.label}`;
      const searchText = [
        it.label,
        grp.label,
        description,
        it.to,
        ...(it.keywords ?? []),
      ].join(' ').toLowerCase();
      out.push({
        id: `${grp.id}:${it.id}`,
        label: it.label,
        groupLabel: grp.label,
        to: it.to,
        description,
        searchText,
        primary: it.status === 'implemented',
      });
    }
  }
  return out;
})();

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
