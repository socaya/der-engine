import { useEffect, useState, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import * as edgeApi from '../api/edgeApi';
import { useOrgUnit } from '../components/OrgUnitContext';
import type { UiIconId } from '../components/UiIcon';
import { PageHeader } from '../components/PageHeader';
// [Phase 6] Extracted helpers that shared.tsx still uses internally.
import { fmtAgo, humaniseJob } from './shared/formatters';

/**
 * Mockup-matched helpers used across the Dashboard, Overview, Sync,
 * Metadata, Data, Queues, History and Users pages (docs/figures/ui/*).
 */

// ────────────────────────────────────────────────────────────────────
// OU picker — crumb pills shown above most mockups
// ────────────────────────────────────────────────────────────────────

export interface OuContext {
  readonly country: string;
  readonly district: string;
  readonly facility: string;
  readonly facilityId: string | null;
  readonly bound: boolean;
}

/** Parse the DER OU binding into a country/district/facility triple. */
export function readOuContext(b: edgeApi.OrgUnitBinding | null): OuContext {
  if (!b || !b.bound) {
    return { country: 'Country', district: 'District', facility: 'Facility', facilityId: null, bound: false };
  }
  const path = b.orgUnitPath ?? '';
  const parts = path.split('/').filter(Boolean);
  const facility = b.orgUnitDisplayName ?? parts[parts.length - 1] ?? 'Facility';
  const district = parts[parts.length - 2] ?? 'District';
  const country = parts[0] ?? 'Country';
  return { country, district, facility, facilityId: b.orgUnitId, bound: true };
}

export function useOuContext(): [OuContext, edgeApi.OrgUnitBinding | null] {
  // Prefer the app-wide OrgUnit context so bind/rebind events on the
  // Organisation unit page propagate everywhere (topbar chip, hero
  // banners, OU breadcrumbs on data pages, etc.). Falls back to a
  // local fetch if the provider isn't mounted (test harnesses).
  const { binding } = useOrgUnit();
  const [local, setLocal] = useState<edgeApi.OrgUnitBinding | null>(null);
  useEffect(() => {
    if (binding == null) {
      edgeApi.getOrgUnitBinding().then(setLocal).catch(() => undefined);
    }
  }, [binding]);
  const b = binding ?? local;
  return [readOuContext(b), b];
}

export function OuPicker({ ctx, right }: {
  ctx: OuContext; right?: ReactNode;
}): JSX.Element {
  return (
    <div className="ea-ou-bar">
      <div className="ea-ou-bar-left">
        <span className="ea-ou-bar-label">Organisation Unit (Single OU)</span>
        <div className="ea-ou-crumbs">
          <span className="ea-ou-crumb">{ctx.country}</span>
          <ChevronRight />
          <span className="ea-ou-crumb">{ctx.district}</span>
          <ChevronRight />
          <span className="ea-ou-crumb ea-ou-crumb--active">{ctx.facility}</span>
        </div>
      </div>
      <div className="ea-ou-bar-right">
        {right ?? (
          <a href="/admin/integration/organisation-unit" className="ea-btn ea-btn--ghost ea-btn--sm">
            View OU Details
          </a>
        )}
      </div>
    </div>
  );
}

function ChevronRight(): JSX.Element {
  return (
    <svg width="14" height="14" viewBox="0 0 24 24" fill="none"
         stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round"
         aria-hidden="true" style={{ color: 'var(--der-ink-300)' }}>
      <path d="M9 18l6-6-6-6" />
    </svg>
  );
}

// ────────────────────────────────────────────────────────────────────
// KPI tile with icon on the left (dashboard mockup style)
// ────────────────────────────────────────────────────────────────────

export function KpiTile({ icon, label, value, caption, tone = 'default', right }: {
  icon?: ReactNode;
  label: string;
  value: ReactNode;
  caption?: ReactNode;
  tone?: 'default' | 'success' | 'warning' | 'danger' | 'info';
  right?: ReactNode;
}): JSX.Element {
  return (
    <div className={`ea-kpi-tile ea-kpi-tile--${tone}`}>
      {icon && <div className="ea-kpi-tile-icon" aria-hidden="true">{icon}</div>}
      <div className="ea-kpi-tile-body">
        <div className="ea-kpi-tile-label">{label}</div>
        <div className="ea-kpi-tile-value">{value}</div>
        {caption && <div className="ea-kpi-tile-caption">{caption}</div>}
      </div>
      {right && <div className="ea-kpi-tile-right">{right}</div>}
    </div>
  );
}

// ────────────────────────────────────────────────────────────────────
// Panel card used throughout the mockups
// ────────────────────────────────────────────────────────────────────

export function Panel({ title, action, children }: {
  title?: string; action?: ReactNode; children: ReactNode;
}): JSX.Element {
  const hasHead = Boolean(title) || Boolean(action);
  return (
    <section className="ea-panel">
      {hasHead && (
        <header className="ea-panel-head">
          {title ? <h2 className="ea-panel-title">{title}</h2> : <span />}
          {action && <div className="ea-panel-action">{action}</div>}
        </header>
      )}
      <div className="ea-panel-body">{children}</div>
    </section>
  );
}

// ────────────────────────────────────────────────────────────────────
// Split layout: scrollable table + right side-drawer with details
// ────────────────────────────────────────────────────────────────────

export function SplitWithDrawer({ main, drawer, drawerOpen }: {
  main: ReactNode; drawer: ReactNode; drawerOpen: boolean;
}): JSX.Element {
  return (
    <div className={'ea-split' + (drawerOpen ? ' ea-split--open' : '')}>
      <div className="ea-split-main">{main}</div>
      <aside className="ea-split-drawer" aria-label="Item details">{drawer}</aside>
    </div>
  );
}

// [Phase 6] Extracted to shared/charts.tsx + shared/formatters.ts.
// Re-exported through this file at the bottom for back-compat.

// ────────────────────────────────────────────────────────────────────
// Sync activity shape — turn a Quartz run (jobName + detail JSON) into
// an operator-friendly activity entry with icon, direction arrow and
// plain-English sentence. Powers /sync/history and /sync/queues.
// ────────────────────────────────────────────────────────────────────

export type SyncActivityDirection = 'in' | 'out' | 'two-way' | 'local';

export interface SyncActivityShape {
  readonly category: string;      // "Metadata pull" / "Data push" / "Referral check" / "Analytics" / etc.
  readonly icon: UiIconId;  // Line-SVG id resolved via <UiIcon>.
  readonly direction: SyncActivityDirection;
  readonly directionArrow: string;      // "←", "→", "↔", "·"
  readonly directionLabel: string;      // "Central → DER" etc.
  readonly sentence: string;      // Plain-English "what happened" line.
}

/** Return the user-visible shape for a Quartz run. */
export function syncActivityShape(jobName: string | null | undefined,
                                   detail: string | null | undefined): SyncActivityShape {
  const name = (jobName ?? '').toUpperCase();
  const parsed = parseDetailObject(detail);

  if (name.includes('METADATA')) {
    return {
      category: 'Metadata pull', icon: 'metadata',
      direction: 'in', directionArrow: '→', directionLabel: 'Central → DER',
      sentence: metadataSentence(parsed),
    };
  }
  if (name.includes('JOURNAL') || name.includes('DRAIN') || name.includes('PUSH')) {
    return {
      category: dataPushCategory(parsed), icon: dataPushIcon(parsed),
      direction: 'out', directionArrow: '→', directionLabel: 'DER → Central',
      sentence: dataPushSentence(parsed),
    };
  }
  if (name.includes('REFERRAL')) {
    return {
      category: 'Referral check', icon: 'referral',
      direction: 'in', directionArrow: '→', directionLabel: 'Central → DER',
      sentence: referralSentence(parsed),
    };
  }
  if (name.includes('ANALYTICS')) {
    return {
      category: 'Analytics refresh', icon: 'analytics',
      direction: 'local', directionArrow: '·', directionLabel: 'DER-local',
      sentence: 'Rebuilt analytics tables.',
    };
  }
  if (name.includes('COMPAT')) {
    return {
      category: 'Compatibility probe', icon: 'compat',
      direction: 'in', directionArrow: '→', directionLabel: 'Central → DER',
      sentence: 'Re-probed DHIS2 version and capabilities.',
    };
  }
  if (name.includes('BACKUP')) {
    return {
      category: 'Backup rotation', icon: 'backup',
      direction: 'local', directionArrow: '·', directionLabel: 'DER-local',
      sentence: 'Rotated backup files.',
    };
  }
  if (name.includes('DRIFT')) {
    return {
      category: 'Drift snapshot', icon: 'drift',
      direction: 'in', directionArrow: '→', directionLabel: 'Central → DER',
      sentence: 'Snapshotted metadata fingerprint vs. central.',
    };
  }
  return {
    category: humaniseJob(jobName ?? '—'), icon: 'cog',
    direction: 'local', directionArrow: '·', directionLabel: 'DER-local',
    sentence: detail ?? 'Background flow.',
  };
}

// ────────────────────────────────────────────────────────────────────
// Entity-type helpers — used by both /sync/history detail breakdowns
// and /sync/queues row rendering.
// ────────────────────────────────────────────────────────────────────

const ENTITY_TYPE_LABEL: Readonly<Record<string, string>> = {
  AGGREGATE_DATA_VALUE: 'Aggregate data',
  AGGREGATE: 'Aggregate data',
  DATA_VALUE_SET: 'Aggregate data',
  EVENT: 'Single event',
  PROGRAM_STAGE_EVENT: 'Tracker event',
  ENROLLMENT: 'Enrollment',
  TRACKED_ENTITY: 'Tracked entity',
  TRACKED_ENTITY_INSTANCE: 'Tracked entity',
  TEI: 'Tracked entity',
  REFERRAL: 'Referral',
  METADATA: 'Metadata',
  DATA_ELEMENT: 'Data element',
  PROGRAM: 'Program',
  ORG_UNIT: 'Organisation unit',
};

/** §2.3.111 R-AG — canonical list of entity types DER journals and
 *  pushes to Central. Mirrors
 *  {@code OperationJournalEntry.EntityType} on the server. Used by
 *  the Data overview and the Data Queue filter so operators always
 *  see every supported type — even when zero rows exist locally. */
/** NFR-25 — Central-acceptance predicate.
 *
 *  Users must be able to tell the difference between a record that
 *  lives only on this edge and one that DHIS2 Central has
 *  authoritatively accepted. Only CENTRAL_ACCEPTED counts as
 *  "on Central" — every other state (PENDING, IN_FLIGHT, RETRYABLE,
 *  CENTRAL_REJECTED, CONFLICT_REVIEW, REQUIRES_APPROVAL, QUARANTINED,
 *  UNKNOWN_OUTCOME, LOCAL_ONLY, null) is treated as local-only
 *  including the cases where central's answer isn't yet known, to
 *  avoid falsely claiming central authoritative acceptance. */
export function isCentralAccepted(
  state: edgeApi.LocalDataSyncState | null | undefined,
): boolean {
  return state === 'CENTRAL_ACCEPTED';
}

/** NFR-25 — unambiguous "local vs. central" badge.
 *
 *  Pairs with the richer sync-state chip (chipShape) on data rows
 *  so operators get the one-glance answer to "has this reached
 *  Central?" without having to decode the state-machine vocabulary. */
export function LocalVsCentralBadge(
  { state, size = 'sm' }:
    { state: edgeApi.LocalDataSyncState | null | undefined;
      size?: 'sm' | 'xs' },
): JSX.Element {
  const onCentral = isCentralAccepted(state);
  const tone = onCentral ? 'success' : 'warning';
  const label = onCentral ? 'On Central' : 'Local only';
  const title = onCentral
    ? 'DHIS2 Central has authoritatively accepted this record.'
    : 'This record lives only on this edge. '
      + 'It has not yet been accepted by DHIS2 Central.';
  const style = size === 'xs'
    ? { fontSize: '12px', padding: '2px 8px' }
    : undefined;
  return (
    <span className={`ea-chip ea-chip--${tone}`}
          title={title}
          data-test={`local-vs-central-${onCentral ? 'central' : 'local'}`}
          style={style}>
      {label}
    </span>
  );
}

/** Compact per-row sync visualisation used in the data tables.
 *
 *  Renders four pieces inline on a single line:
 *     [DER icon] → [DHIS2 icon]  Label
 *
 *  Each icon carries a coloured dot in its top-right corner that
 *  reflects the pipeline state — DER is always success (data is
 *  stored locally the moment the row appears); DHIS2 is success
 *  once CENTRAL_ACCEPTED, otherwise the tone of the current state
 *  (muted when pending, warning when retrying/review/approval,
 *  danger when rejected/quarantined).
 *
 *  Pairs with (and supersedes) the old pair of
 *  LocalVsCentralBadge + separate sync-state chip, which wrapped
 *  onto two visual rows in the compact DER Soft UI tables. */
export function SyncPath(
  { state, dataTest }:
    { state: edgeApi.LocalDataSyncState | null | undefined;
      /** Optional `data-test` attribute carried on the outer span.
       *  The data screens pass `data-{area}-chip-{STATE}` so the
       *  existing test contract keeps working after the chip was
       *  replaced by the icon path. */
      dataTest?: string },
): JSX.Element {
  /* Audit §5.1: SyncPath previously rendered as a DER→DHIS2 icon
   * arrow with a trailing label — visually novel and not habitual
   * across the rest of the admin UI, which uses the quiet <Status>
   * marker everywhere else for state. We now delegate to <Status>
   * (same tone palette) wrapped in a span that keeps the existing
   * data-{area}-chip-{STATE} contract for the data-browse tests. */
  const { tone, label } = syncPathDisplay(state);
  const onCentral = isCentralAccepted(state);
  const title = onCentral
    ? 'Stored locally on DER and accepted by Central DHIS2.'
    : 'Stored locally on DER. Not yet accepted by Central DHIS2.';
  return (
    <span data-test={dataTest}>
      <Status tone={tone === 'info' ? 'info' : tone} title={title}>
        {label}
      </Status>
    </span>
  );
}

function syncPathDisplay(state: edgeApi.LocalDataSyncState | null | undefined):
  { tone: 'success' | 'info' | 'muted' | 'warning' | 'danger';
    label: string } {
  switch (state) {
    case 'CENTRAL_ACCEPTED':   return { tone: 'success', label: 'Synced' };
    case 'PENDING':            return { tone: 'info',    label: 'Pending push' };
    case 'IN_FLIGHT':          return { tone: 'info',    label: 'Sending' };
    case 'RETRYABLE':          return { tone: 'warning', label: 'Retrying' };
    case 'CENTRAL_REJECTED':   return { tone: 'danger',  label: 'Rejected' };
    case 'CONFLICT_REVIEW':    return { tone: 'warning', label: 'Conflict' };
    case 'REQUIRES_APPROVAL':  return { tone: 'warning', label: 'Approval' };
    case 'QUARANTINED':        return { tone: 'danger',  label: 'Quarantined' };
    case 'UNKNOWN_OUTCOME':    return { tone: 'warning', label: 'Unknown' };
    case null: case undefined: return { tone: 'muted',   label: 'Local only' };
    default:                   return { tone: 'muted',   label: String(state) };
  }
}

export const JOURNAL_ENTITY_TYPES: ReadonlyArray<string> = [
  'AGGREGATE_DATA_VALUE',
  'EVENT',
  'TRACKED_ENTITY',
  'ENROLLMENT',
  'PROGRAM_STAGE_EVENT',
];

/** §2.3.115 R-AL — row-vs-binding scope check.
 *
 *  A row is in-scope when its {@code orgUnitUid} is referenced by any
 *  segment of the edge's bound-OU path (which is a `/`-joined chain
 *  like {@code /root/region/district/facility}). Unbound edges — or
 *  edges without a resolved path — treat every row as in-scope.
 *
 *  Shared between {@code DataTeiDetail}, {@code DataEventDetail},
 *  {@code DataAggregateDetail}, and the Dashboard scope-audit tile. */
export function isInEdgeOrgUnitScope(
  rowOrgUnitUid: string | null | undefined,
  edgeOrgUnitPath: string | null | undefined,
): boolean {
  if (!edgeOrgUnitPath) return true;
  if (!rowOrgUnitUid)   return true;
  return edgeOrgUnitPath.split('/').some((seg) => seg === rowOrgUnitUid);
}

/** §2.3.115 R-AL — the labelled warning banner rendered when a detail
 *  page's row sits outside the edge's bound OU subtree. Factored out
 *  so every row-detail screen shows the same copy / affordance. */
export function OutOfScopeBanner(
  { rowOrgUnit, rowOrgUnitName, edgeOuName, edgeOuId,
    entityKindLabel }:
    {
      rowOrgUnit: string;
      rowOrgUnitName: string | null;
      edgeOuName: string | null;
      edgeOuId: string | null;
      entityKindLabel: string;    // "TEI" | "event" | "data value"
    },
): JSX.Element {
  return (
    <div data-test="row-out-of-scope"
         style={{
           padding: '14px 16px', marginBottom: 14,
           background: 'var(--der-warning-wash, #fef8eb)',
           border: '1px solid var(--der-warning-ink, #8f5708)',
           borderRadius: 'var(--r-md, 8px)', fontSize: 'var(--fs-sm)',
           lineHeight: 1.5,
           color: 'var(--der-ink-900)',
         }}>
      <strong>Out-of-scope record.</strong>{' '}
      This {entityKindLabel} is captured at
      {' '}<strong>{rowOrgUnitName ?? rowOrgUnit}</strong>
      {' '}({rowOrgUnit}), which is outside the OU this edge is bound
      to{' '}
      (<strong>{edgeOuName ?? edgeOuId}</strong>
      {edgeOuId ? ` · ${edgeOuId}` : ''}).{' '}
      Possible causes: data from a previous OU binding, a referral
      ingested before the current binding, or a bypass of the OU
      scope interceptor. The row is still shown so operators can
      triage; it will keep syncing to Central with its stored OU.{' '}
      <Link to="/integration/organisation-unit"
             data-cross-module="Settings">
        Change edge OU binding →
      </Link>
    </div>
  );
}

type EntityIconId = UiIconId;

const ENTITY_TYPE_ICON: Readonly<Record<string, EntityIconId>> = {
  AGGREGATE_DATA_VALUE: 'aggregate',
  AGGREGATE: 'aggregate',
  DATA_VALUE_SET: 'aggregate',
  EVENT: 'event',
  PROGRAM_STAGE_EVENT: 'tracker-event',
  ENROLLMENT: 'enrollment',
  TRACKED_ENTITY: 'tei',
  TRACKED_ENTITY_INSTANCE: 'tei',
  TEI: 'tei',
  REFERRAL: 'referral',
  METADATA: 'metadata',
  DATA_ELEMENT: 'data-element',
  PROGRAM: 'program',
  ORG_UNIT: 'org-unit',
};

/** §2.3.80 R-B/1 — entityType → DHIS2 metadata resource key.
 *  Used by Sync Attention conflict detail to deep-link to the
 *  schema that defines the entity that failed to sync. The ids
 *  are DHIS2 Web-API resource names so they also work with the
 *  mirror browser at `/dhis2/metadata?resource=…`. Returns null
 *  when the entity has no meaningful metadata counterpart (e.g.
 *  generic METADATA ops). */
const ENTITY_METADATA_RESOURCE: Readonly<Record<string, string>> = {
  DATA_ELEMENT:              'dataElements',
  AGGREGATE:                 'dataSets',
  AGGREGATE_DATA_VALUE:      'dataSets',
  DATA_VALUE_SET:            'dataSets',
  EVENT:                     'programs',
  PROGRAM_STAGE_EVENT:       'programStages',
  ENROLLMENT:                'programs',
  TRACKED_ENTITY:            'trackedEntityTypes',
  TRACKED_ENTITY_INSTANCE:   'trackedEntityTypes',
  TEI:                       'trackedEntityTypes',
  REFERRAL:                  'relationshipTypes',
  PROGRAM:                   'programs',
  ORG_UNIT:                  'organisationUnits',
};

export function metadataResourceForEntity(
  entityType: string | null | undefined
): string | null {
  if (!entityType) return null;
  return ENTITY_METADATA_RESOURCE[entityType.toUpperCase()] ?? null;
}

/** §2.3.91 R-D/1 — entityType → Data module list route for the Sync
 *  Attention backlink. Lets an admin troubleshooting a conflict jump
 *  straight to the local data table that holds the failing row:
 *   - AGGREGATE_DATA_VALUE / AGGREGATE / DATA_VALUE_SET → /data/aggregate
 *   - EVENT                                             → /data/events
 *   - TRACKED_ENTITY_* / ENROLLMENT / PROGRAM_STAGE_EVENT → /data/tracker
 *  Returns null for entity kinds with no local-store counterpart
 *  (e.g. METADATA ops). */
const ENTITY_DATA_ROUTE: Readonly<Record<string, string>> = {
  AGGREGATE_DATA_VALUE:      '/data/aggregate',
  AGGREGATE:                 '/data/aggregate',
  DATA_VALUE_SET:            '/data/aggregate',
  EVENT:                     '/data/events',
  PROGRAM_STAGE_EVENT:       '/data/tracker',
  ENROLLMENT:                '/data/tracker',
  TRACKED_ENTITY:            '/data/tracker',
  TRACKED_ENTITY_INSTANCE:   '/data/tracker',
  TEI:                       '/data/tracker',
};

export function dataModuleRouteForEntity(
  entityType: string | null | undefined
): string | null {
  if (!entityType) return null;
  return ENTITY_DATA_ROUTE[entityType.toUpperCase()] ?? null;
}

/** Humanised module label for the "Open in Data" button. */
export function dataModuleLabelForEntity(
  entityType: string | null | undefined
): string {
  const route = dataModuleRouteForEntity(entityType);
  switch (route) {
    case '/data/aggregate': return 'Open in Aggregate';
    case '/data/events':    return 'Open in Events';
    case '/data/tracker':   return 'Open in Tracker';
    default:                return 'Open in Data';
  }
}

/** Humanise an entityType enum value. */
export function entityTypeLabel(type: string | null | undefined): string {
  if (!type) return 'Operation';
  const key = type.toUpperCase();
  return ENTITY_TYPE_LABEL[key] ?? humaniseJob(type);
}

/** Icon id (UiIcon) for an entityType enum value. */
export function entityTypeIcon(type: string | null | undefined): EntityIconId {
  if (!type) return 'cog';
  const key = type.toUpperCase();
  return ENTITY_TYPE_ICON[key] ?? 'cog';
}

function dataPushCategory(d: Record<string, unknown>): string {
  const byType = d.byType;
  if (byType && typeof byType === 'object') {
    const keys = Object.keys(byType);
    if (keys.length === 1) return `${entityTypeLabel(keys[0])} push`;
    if (keys.length > 1) return 'Mixed data push';
  }
  return 'Data push';
}

function dataPushIcon(d: Record<string, unknown>): EntityIconId {
  const byType = d.byType;
  if (byType && typeof byType === 'object') {
    const keys = Object.keys(byType);
    if (keys.length === 1) return entityTypeIcon(keys[0]);
  }
  return 'push';
}

/** Pull the byType breakdown out of a detail JSON blob, if present. */
export function parseByType(detail: string | null | undefined): ReadonlyArray<readonly [string, number]> {
  const parsed = parseDetailObject(detail);
  const byType = parsed.byType;
  if (!byType || typeof byType !== 'object') return [];
  const out: Array<[string, number]> = [];
  for (const [k, v] of Object.entries(byType as Record<string, unknown>)) {
    const n = typeof v === 'number' ? v : Number(v);
    if (Number.isFinite(n)) out.push([k, n]);
  }
  return out;
}

/** Return the parsed detail JSON as an entry list for drawer rendering. */
export function detailEntries(detail: string | null | undefined): ReadonlyArray<readonly [string, string]> {
  const parsed = parseDetailObject(detail);
  const out: Array<[string, string]> = [];
  for (const [k, v] of Object.entries(parsed)) {
    if (k === 'byType' || k === 'operationIds') continue;
    out.push([k, typeof v === 'object' ? JSON.stringify(v) : String(v)]);
  }
  return out;
}

// ────────────────────────────────────────────────────────────────────
// Operator-facing state language (per DER Sync requirements §20).
// Backend state is detailed — operators see 6 states.
// ────────────────────────────────────────────────────────────────────

export type OperatorState = 'Waiting' | 'Sending' | 'Sent' | 'Retrying' | 'Rejected' | 'Needs review';

const BACKEND_TO_OPERATOR: Readonly<Record<string, OperatorState>> = {
  PENDING: 'Waiting',
  QUEUED: 'Waiting',
  IN_FLIGHT: 'Sending',
  SYNCHRONISING: 'Sending',
  CENTRAL_ACCEPTED: 'Sent',
  ACCEPTED: 'Sent',
  SUCCESS: 'Sent',
  SUCCEEDED: 'Sent',
  RETRYABLE: 'Retrying',
  RETRY_PENDING: 'Retrying',
  UNKNOWN_OUTCOME: 'Retrying',
  CENTRAL_REJECTED: 'Rejected',
  REJECTED: 'Rejected',
  FAILED: 'Rejected',
  FAILURE: 'Rejected',
  CONFLICT_REVIEW: 'Needs review',
  CONFLICT: 'Needs review',
  REQUIRES_REVIEW: 'Needs review',
};

export function operatorState(backend: string | null | undefined): OperatorState {
  if (!backend) return 'Waiting';
  return BACKEND_TO_OPERATOR[backend.toUpperCase()] ?? 'Waiting';
}

/** Tone (chip colour) for an operator-facing state. */
export function operatorStateTone(s: OperatorState): 'success' | 'warning' | 'danger' | 'info' | 'muted' {
  switch (s) {
    case 'Sent': return 'success';
    case 'Rejected': return 'danger';
    case 'Needs review': return 'warning';
    case 'Sending': return 'info';
    case 'Retrying': return 'warning';
    case 'Waiting': return 'muted';
  }
}

// ────────────────────────────────────────────────────────────────────
// Status — quiet status indicator used in table cells.
// Replaces the background-filled pill chip with a small line-icon
// prefix + tone-coloured text. Classic ✓ / ✕ / ⚠ / ◦ glyphs — not
// playful shapes — so the result column reads as hierarchy, not
// highlight.
// ────────────────────────────────────────────────────────────────────

export type StatusTone = 'success' | 'warning' | 'danger' | 'info' | 'muted';

function StatusIcon({ tone }: { tone: StatusTone }): JSX.Element {
  const common = {
    width: 12, height: 12, viewBox: '0 0 12 12', fill: 'none',
    stroke: 'currentColor', strokeWidth: 1.75,
    strokeLinecap: 'round' as const, strokeLinejoin: 'round' as const,
    'aria-hidden': true, focusable: false,
  };
  switch (tone) {
    case 'success':
      return <svg {...common}><path d="M2.5 6.5l2.2 2.2L9.5 3.8" /></svg>;
    case 'danger':
      return <svg {...common}><path d="M3 3l6 6M9 3l-6 6" /></svg>;
    case 'warning':
      return <svg {...common}><path d="M6 2.2l4.3 7.6H1.7L6 2.2z" /><path d="M6 5v2.2" /><circle cx="6" cy="8.6" r="0.4" fill="currentColor" stroke="none" /></svg>;
    case 'info':
      return <svg {...common}><circle cx="6" cy="6" r="4" /><path d="M6 5.4v2.6" /><circle cx="6" cy="4.1" r="0.35" fill="currentColor" stroke="none" /></svg>;
    case 'muted':
      return <svg {...common}><path d="M2.5 6h7" /></svg>;
  }
}

/** Quiet status marker — tone-coloured text with a small line-icon prefix.
 *  Use in table result/status columns instead of background-filled chips. */
export function Status(
  { tone, children, title }: { tone: StatusTone; children: ReactNode; title?: string }
): JSX.Element {
  return (
    <span className={`ea-status ea-status--${tone}`} title={title}>
      <StatusIcon tone={tone} />
      <span>{children}</span>
    </span>
  );
}

// ────────────────────────────────────────────────────────────────────
// SyncStatusBar — compact one-liner replacement for the chunky
// hero-style status cards. Status tone + text + optional actions on
// a single row, no large icon slot.
// ────────────────────────────────────────────────────────────────────

export type SyncStatusTone = 'success' | 'warning' | 'danger' | 'info' | 'muted';

/** Quiet page header: title + optional status chip inline with the h1,
 *  short subtitle (details) beneath, and action buttons right-aligned.
 *  No card background, no accent stripes — matches the standard
 *  `.ea-screen-header` pattern used by the rest of the admin UI. */
export function SyncStatusBar({ tone, title, statusLabel, details, subtitle, actions }: {
  tone: SyncStatusTone;
  title: string;
  statusLabel?: string;
  details?: ReactNode;
  subtitle?: ReactNode;
  actions?: ReactNode;
}): JSX.Element {
  const sub = subtitle ?? details;
  const statusTone: StatusTone = tone === 'info' ? 'info' : tone;
  return (
    <PageHeader
      testId="sync-status-header"
      title={(
        <span style={{ display: 'flex', alignItems: 'center',
                        gap: 10, flexWrap: 'wrap' }}>
          <span data-test="sync-status-title">{title}</span>
          {statusLabel && (
            <Status tone={statusTone}>{statusLabel}</Status>
          )}
        </span>
      )}
      subtitle={sub}
      actions={actions}
    />
  );
}

/** Poll /edge-api/v1/dhis2/ping every 15 s so screens can key off a
 *  live-probed central-reachability signal rather than the stale
 *  compat snapshot. The server caches the probe for 10 s, so N tabs
 *  polling in parallel still only ever fan out to Central every 10 s. */
export function useCentralReachable(): { reachable: boolean | null; latencyMs: number | null; message: string | null } {
  const [snap, setSnap] = useState<edgeApi.PingSnapshot | null>(null);
  useEffect(() => {
    let cancel = false;
    async function tick(): Promise<void> {
      try {
        const s = await edgeApi.dhis2Ping();
        if (!cancel) setSnap(s);
      } catch { /* ignore — leave previous snapshot */ }
    }
    tick().catch(() => undefined);
    const id = window.setInterval(() => { tick().catch(() => undefined); }, 15_000);
    return () => { cancel = true; window.clearInterval(id); };
  }, []);
  return {
    reachable: snap == null ? null : snap.reachable,
    latencyMs: snap?.latencyMs ?? null,
    message: snap?.message ?? null,
  };
}

/** Confirmation helper for destructive actions (§13.4 / P1 line in
 *  UI Visibility standard). Returns a wrapped onClick that pops a
 *  native browser confirm with an explicit effect message. */
export function confirmThenRun(effect: string, onConfirm: () => void): void {
  const text = `${effect}\n\nThis action cannot be undone from this screen.`;
  if (typeof window !== 'undefined' && window.confirm(text)) onConfirm();
}

/** Back-link rendered above a details page title. */
export function BackLink({ to, label }: { to: string; label: string }): JSX.Element {
  return (
    <Link to={to}
          style={{
            display: 'inline-flex', alignItems: 'center', gap: 6,
            fontSize: 'var(--fs-sm)', color: 'var(--der-ink-500)',
            marginBottom: 8, textDecoration: 'none',
          }}>
      ← {label}
    </Link>
  );
}

/** §2.3.80 R-B/2 + R-B/3 — a persistent chip rendered under the
 *  SyncStatusBar when a list screen (Sync Data, Sync Attention,
 *  Drafts) is reached via a cross-module filter URL
 *  (`?workflowRunId=…`). Shows the originating context, offers a
 *  one-click return to the originating page, and a Clear button
 *  to drop the filter. The chip is purely a UX surface for now —
 *  server-side filter columns land with R-A-data; until then we
 *  render a quiet "data-driven filter pending" note so admins
 *  know the destination list isn't yet narrowed. */
export function ScopedFilterChip(
  { label, openTo, openLabel, onClear, hint }:
    { label: string;
      openTo: string;
      openLabel: string;
      onClear(): void;
      hint?: string }
): JSX.Element {
  return (
    <div className="ea-scope-chip"
         role="status"
         data-test="scoped-filter-chip"
         style={{
           display: 'flex', alignItems: 'center', flexWrap: 'wrap',
           gap: 10, marginBottom: 12, padding: '10px 14px',
           border: '1px solid var(--der-primary-ink, #0b3d70)',
           background: 'var(--der-primary-wash, #f0f6fd)',
           borderRadius: 'var(--r-md, 8px)', fontSize: 'var(--fs-sm)',
           color: 'var(--der-ink-900)',
         }}>
      <span style={{ fontWeight: 600 }}>Scope:</span>
      <span>{label}</span>
      <Link to={openTo}
            className="ea-btn ea-btn--ghost ea-btn--sm"
            style={{ marginLeft: 'auto' }}>
        {openLabel}
      </Link>
      <button type="button"
              className="ea-btn ea-btn--ghost ea-btn--sm"
              data-test="scoped-filter-clear"
              onClick={onClear}>
        Clear
      </button>
      {hint && (
        <div style={{ flexBasis: '100%', color: 'var(--der-ink-500)',
                        fontSize: 'var(--fs-xs)', marginTop: 2 }}>
          {hint}
        </div>
      )}
    </div>
  );
}

export interface BreadcrumbItem {
  readonly label: string;
  /** Omit on the current (last) page item. Non-last items without `to`
   *  render as muted labels (useful for grouping concepts that aren't
   *  routes, e.g. "Monitoring" when there's no `/monitoring` route). */
  readonly to?: string;
}

/** Breadcrumb trail rendered above a detail page's status bar. §2.3.79
 *  — introduced to give drill-down pages (/workflows/monitoring/runs/*,
 *  /sync/history/*, /devices/*) explicit section context so a user
 *  arriving via a direct URL can navigate without guessing. */
export function Breadcrumbs(
  { items, testId }: { items: ReadonlyArray<BreadcrumbItem>; testId?: string }
): JSX.Element {
  return (
    <nav aria-label="Breadcrumb"
         data-test={testId}
         className="ea-breadcrumbs"
         style={{
           display: 'flex', alignItems: 'center', flexWrap: 'wrap',
           gap: 6, marginBottom: 8, fontSize: 'var(--fs-sm)',
           color: 'var(--der-ink-500)',
         }}>
      {items.map((item, i) => {
        const last = i === items.length - 1;
        return (
          <span key={`${item.label}-${i}`}
                style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}>
            {item.to && !last ? (
              <Link to={item.to}
                    style={{ color: 'var(--der-ink-500)', textDecoration: 'none' }}>
                {item.label}
              </Link>
            ) : (
              <span style={{
                      color: last ? 'var(--der-ink-900)' : undefined,
                      fontWeight: last ? 500 : undefined,
                    }}>
                {item.label}
              </span>
            )}
            {!last && <span aria-hidden="true" style={{ opacity: 0.5 }}>›</span>}
          </span>
        );
      })}
    </nav>
  );
}

/** Inline spinner for in-progress sync actions. */
export function Spinner({ size = 12 }: { size?: number }): JSX.Element {
  return (
    <span aria-hidden="true"
          style={{
            display: 'inline-block',
            width: size, height: size,
            border: `2px solid currentColor`,
            borderTopColor: 'transparent',
            borderRadius: '50%',
            animation: 'der-spin 0.8s linear infinite',
            verticalAlign: 'middle',
          }} />
  );
}

// Inject the spin keyframes once per page load.
if (typeof document !== 'undefined' && !document.getElementById('der-spin-kf')) {
  const s = document.createElement('style');
  s.id = 'der-spin-kf';
  s.textContent = '@keyframes der-spin { to { transform: rotate(360deg); } }'
    + ' @keyframes der-prog { 0% { transform: translateX(-100%); } 100% { transform: translateX(100%); } }';
  document.head.appendChild(s);
}

// ────────────────────────────────────────────────────────────────────
// useTriggerAndWatch — trigger a Quartz job and poll until a new run
// for that job shows up with a terminal outcome. Returns a tuple of
// `[state, run]` where state is 'idle' | 'triggering' | 'running' |
// 'done' | 'failed' | 'timeout', and run is the matching JobRun once
// detected. Used by /sync overview + /sync/metadata + /sync/data to
// show progress on the Pull / Push actions.
// ────────────────────────────────────────────────────────────────────

export type TriggerState = 'idle' | 'triggering' | 'running' | 'done' | 'failed' | 'timeout';

export function useTriggerAndWatch(): {
  state: TriggerState;
  message: string;
  trigger: (jobName: string) => Promise<void>;
  reset: () => void;
} {
  const [state, setState] = useState<TriggerState>('idle');
  const [message, setMessage] = useState<string>('');

  async function trigger(jobName: string): Promise<void> {
    setState('triggering');
    setMessage('Starting…');
    let baseline: number;
    try {
      const before = await edgeApi.listJobs(10);
      baseline = before
        .filter((j) => j.jobName === jobName)
        .map((j) => Date.parse(j.startedAt))
        .reduce((a, b) => Math.max(a, b), 0);
    } catch {
      baseline = Date.now();
    }
    try {
      const r = await edgeApi.triggerJob(jobName);
      if (r.error) { setState('failed'); setMessage(r.error); return; }
      setState('running');
      setMessage('Running…');
    } catch (e) {
      setState('failed');
      setMessage(e instanceof Error ? e.message : String(e));
      return;
    }
    // Poll for completion. 2s cadence, 60s cap.
    const deadline = Date.now() + 60_000;
    while (Date.now() < deadline) {
      await new Promise((r) => setTimeout(r, 2000));
      try {
        const now = await edgeApi.listJobs(20);
        const fresh = now.find((j) =>
          j.jobName === jobName && Date.parse(j.startedAt) > baseline);
        if (fresh) {
          const ok = fresh.outcome === 'SUCCEEDED' || fresh.outcome === 'SUCCESS';
          const failed = fresh.outcome === 'FAILED' || fresh.outcome === 'FAILURE';
          if (ok || failed) {
            setState(ok ? 'done' : 'failed');
            const summary = summariseJobDetail(fresh.detail);
            setMessage(ok
              ? (summary ? `Completed · ${summary}` : 'Completed.')
              : (summary ? `Failed · ${summary}` : 'Failed.'));
            return;
          }
          // Found a run but no outcome yet — keep polling.
          setMessage('Running…');
        }
      } catch { /* keep polling */ }
    }
    setState('timeout');
    setMessage('Still running in the background — check History for the result.');
  }

  function reset(): void {
    setState('idle'); setMessage('');
  }

  return { state, message, trigger, reset };
}

function summariseJobDetail(detail: string | null | undefined): string {
  const parsed = parseDetailObject(detail);
  const parts: string[] = [];
  if (typeof parsed.accepted === 'number' && parsed.accepted > 0) parts.push(`${parsed.accepted} accepted`);
  if (typeof parsed.rejected === 'number' && parsed.rejected > 0) parts.push(`${parsed.rejected} rejected`);
  if (typeof parsed.conflicts === 'number' && parsed.conflicts > 0) parts.push(`${parsed.conflicts} need review`);
  if (typeof parsed.picked === 'number' && parsed.picked === 0 && parts.length === 0) {
    return 'nothing to send';
  }
  if (typeof parsed.pulled === 'number') parts.push(`${parsed.pulled} updates`);
  return parts.join(' · ');
}

/** Pull the operationIds list out of a detail JSON blob, if present. */
export function parseOperationIds(detail: string | null | undefined): ReadonlyArray<string> {
  const parsed = parseDetailObject(detail);
  const arr = parsed.operationIds;
  if (!Array.isArray(arr)) return [];
  return arr.filter((x): x is string => typeof x === 'string');
}

function parseDetailObject(detail: string | null | undefined): Record<string, unknown> {
  if (!detail) return {};
  try {
    const obj = JSON.parse(detail);
    return (obj && typeof obj === 'object') ? obj as Record<string, unknown> : {};
  } catch {
    return {};
  }
}

function num(v: unknown): number | null {
  return typeof v === 'number' ? v : null;
}

function metadataSentence(d: Record<string, unknown>): string {
  const pulled = num(d.pulled) ?? num(d.mirrored);
  if (pulled != null && pulled > 0) return `Mirrored ${pulled.toLocaleString()} metadata records from DHIS2.`;
  if (pulled === 0) return 'Metadata already up to date.';
  return 'Pulled metadata from DHIS2.';
}

function dataPushSentence(d: Record<string, unknown>): string {
  const picked = num(d.picked);
  const accepted = num(d.accepted);
  const rejected = num(d.rejected);
  const conflicts = num(d.conflicts);
  const retryable = num(d.retryable);
  if (picked != null && picked === 0 && !accepted && !rejected) {
    return 'Nothing waiting to send — queue was empty.';
  }
  const byType = d.byType && typeof d.byType === 'object'
    ? Object.entries(d.byType as Record<string, unknown>)
        .map(([k, v]) => `${v} ${entityTypeLabel(k).toLowerCase()}`)
        .join(' · ')
    : '';
  const outcomes: string[] = [];
  if (accepted) outcomes.push(`${accepted} accepted`);
  if (rejected) outcomes.push(`${rejected} rejected`);
  if (conflicts) outcomes.push(`${conflicts} needed review`);
  if (retryable) outcomes.push(`${retryable} to retry`);
  if (byType && outcomes.length) return `Pushed ${byType} · ${outcomes.join(' · ')}.`;
  if (byType) return `Picked ${byType} to push.`;
  if (outcomes.length) return `Pushed to DHIS2 · ${outcomes.join(' · ')}.`;
  if (picked != null) return `Picked ${picked.toLocaleString()} operations to push.`;
  return 'Pushed outgoing data to DHIS2.';
}

function referralSentence(d: Record<string, unknown>): string {
  const found = num(d.found) ?? num(d.pulled);
  if (found != null && found > 0) return `Pulled ${found} inbound referrals.`;
  if (found === 0) return 'No new inbound referrals.';
  return 'Checked for inbound referrals.';
}

// ────────────────────────────────────────────────────────────────────
// Entity-type icons for /sync/queues rows (incoming + outgoing)
// ────────────────────────────────────────────────────────────────────

const QUEUE_ICON_BY_TYPE: Readonly<Record<string, string>> = {
  DATA_VALUE_SET: '🩺',
  AGGREGATE: '🩺',
  AGGREGATE_PUSH: '🩺',
  EVENT: '📝',
  EVENT_PUSH: '📝',
  ENROLLMENT: '📋',
  TRACKED_ENTITY: '👤',
  TRACKED_ENTITY_INSTANCE: '👤',
  TEI: '👤',
  REFERRAL: '📥',
  METADATA: '📦',
  DATA_ELEMENT: '🧮',
  PROGRAM: '🗂',
  ORG_UNIT: '🏥',
};

/** Pick a single emoji icon for a queue row based on its type / kind. */
export function queueEntityIcon(type: string | null | undefined): string {
  if (!type) return '⚙';
  const key = type.toUpperCase();
  return QUEUE_ICON_BY_TYPE[key] ?? '⚙';
}

/** Human-readable label for a queue entity type. Keeps the raw as a tooltip. */
export function queueEntityLabel(type: string | null | undefined): string {
  if (!type) return 'Operation';
  const key = type.toUpperCase();
  const map: Record<string, string> = {
    DATA_VALUE_SET: 'Aggregate data',
    AGGREGATE: 'Aggregate data',
    AGGREGATE_PUSH: 'Aggregate data',
    EVENT: 'Event',
    EVENT_PUSH: 'Event',
    ENROLLMENT: 'Enrollment',
    TRACKED_ENTITY: 'Tracked entity',
    TRACKED_ENTITY_INSTANCE: 'Tracked entity',
    TEI: 'Tracked entity',
    REFERRAL: 'Referral',
    METADATA: 'Metadata',
    DATA_ELEMENT: 'Data element',
    PROGRAM: 'Program',
    ORG_UNIT: 'Organisation unit',
  };
  return map[key] ?? humaniseJob(type);
}

// ────────────────────────────────────────────────────────────────────
// DrawerTabs — simple tab navigation used in modernised side-drawers
// ────────────────────────────────────────────────────────────────────

export interface DrawerTab {
  readonly id: string;
  readonly label: string;
  readonly badge?: string | number;
}

export function DrawerTabs({ tabs, active, onChange }: {
  tabs: ReadonlyArray<DrawerTab>;
  active: string;
  onChange: (id: string) => void;
}): JSX.Element {
  return (
    <div className="ea-section-tabs" role="tablist" style={{ marginBottom: 14 }}>
      {tabs.map((t) => {
        const isActive = t.id === active;
        return (
          <button key={t.id} type="button" role="tab" aria-selected={isActive}
                  data-test={`drawer-tab-${t.id}`}
                  className={'ea-section-tab' + (isActive ? ' ea-section-tab--active' : '')}
                  onClick={() => onChange(t.id)}>
            <span>{t.label}</span>
            {t.badge !== undefined && t.badge !== '' && (
              <span style={{
                marginLeft: 6,
                background: isActive ? 'var(--der-primary)' : 'var(--der-ink-100)',
                color: isActive ? 'white' : 'var(--der-ink-700)',
                fontSize: 'var(--fs-2xs)', fontWeight: 700, padding: '2px 8px', borderRadius: 999,
                minWidth: 20, textAlign: 'center', display: 'inline-block',
              }}>{t.badge}</span>
            )}
          </button>
        );
      })}
    </div>
  );
}

/** Phase 09.5 — ADR-0034 "last pulled {ago}" chip. One instance per
 *  entity type (AGGREGATE / EVENT / TRACKER); the component fetches
 *  /data/pull/cursors once on mount and renders the one row that
 *  matches the current entityType scope. Silently hides when the
 *  puller has never run (no cursor row) so fresh installs don't
 *  stare at an empty "Last pulled —" placeholder. */
export function LastPulledChip(
  { entityType }: { entityType: 'AGGREGATE' | 'EVENT' | 'TRACKER' },
): JSX.Element | null {
  const [row, setRow] = useState<edgeApi.DataPullCursorRow | null>(null);
  useEffect(() => {
    let alive = true;
    edgeApi.fetchDataPullCursors()
      .then((r) => {
        if (!alive) return;
        const match = r.cursors.find((c) => c.entityType === entityType);
        setRow(match ?? null);
      })
      .catch(() => undefined);
    return () => { alive = false; };
  }, [entityType]);
  if (!row || !row.lastPulledAt) return null;
  const warn = row.consecutiveFailures > 0;
  return (
    <span data-test={`last-pulled-${entityType.toLowerCase()}`}
          title={row.lastError
            ? `Last pull error: ${row.lastError}`
            : `Watermark advanced at ${row.lastPulledAt}`}
          style={{ color: warn ? 'var(--der-warning-ink)' : 'var(--der-ink-500)' }}>
      Last pulled{' '}
      <strong style={{ color: warn ? 'var(--der-warning-ink)' : 'var(--der-ink-900)' }}>
        {fmtAgo(row.lastPulledAt)}
      </strong>
      {warn && (
        <> · <span>{row.consecutiveFailures} failure{row.consecutiveFailures === 1 ? '' : 's'}</span></>
      )}
    </span>
  );
}


// ----- Phase 6 barrel re-exports (keep existing imports working) -----
export {
  Ring, MiniBarChart, Donut, Dot,
  type DonutSlice,
} from './shared/charts';
export {
  usePaged, TablePager,
} from './shared/pagination';
export {
  RowMenu, RelatedMenu,
  type RowMenuItem, type RelatedMenuItem,
} from './shared/menus';
export { JsonViewer } from './shared/json-viewer';
export {
  fmtBytes, fmtDur, fmtAgo, fmtDate,
  humaniseJob, humaniseTrigger, humaniseState,
  describeCron, relatedLinksForJob,
} from './shared/formatters';
