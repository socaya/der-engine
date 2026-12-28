import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import * as edgeApi from '../api/edgeApi';
import { ErrorBlock, LoadingBlock } from '../components/ScreenStates';
import { PageHeader } from '../components/PageHeader';
import { Dialog } from '../components/Dialog';
import { Panel, RowMenu, type RowMenuItem, usePaged, TablePager } from './shared';

/** UI-1 — unified devices view.
 *
 *  <p>Before this screen, DER had three competing device surfaces:
 *  {@code /devices} (DHIS2 fleet registry), {@code /fleet} (fleet
 *  peers), {@code /network/clients} (LAN mesh clients). Operators
 *  saw devices in one but not another, and sessions landing at
 *  localhost:5174 went missing from the mesh view entirely because
 *  loopback browsers never register in network_client.</p>
 *
 *  <p>This one screen merges both registries via the new
 *  /devices/unified endpoint and surfaces every device the DER has
 *  seen, with chips identifying which registries each device appears
 *  in. A "Needs approval" filter defaults ON so freshly-enrolled
 *  sessions show up immediately.</p> */
export function DevicesScreen(
  { api = edgeApi }:
  { api?: Pick<typeof edgeApi, 'listUnifiedDevices'
            | 'approveDevice' | 'suspendDevice' | 'revokeDevice'
            | 'resetDeviceUnlock'
            | 'getDeviceApprovalPolicy' | 'setDeviceApprovalPolicy'> } = {},
): JSX.Element {
  const [searchParams, setSearchParams] = useSearchParams();
  const hasExplicitFilter = searchParams.has('filter');
  const initialFilter = (searchParams.get('filter')
      ?? 'PENDING') as FilterKey;
  const initialSource = (searchParams.get('source')
      ?? 'ALL') as SourceFilter;
  const initialSearch = searchParams.get('q') ?? '';
  const autoAdjustedRef = useRef(false);

  const [rows, setRows] = useState<edgeApi.UnifiedDevice[] | null>(null);
  const [err, setErr] = useState<string | null>(null);
  const [busy, setBusy] = useState<string | null>(null);
  const [confirmAction, setConfirmAction] = useState<{
    action: 'approve' | 'suspend' | 'revoke' | 'resetUnlock';
    id: string;
    name: string;
  } | null>(null);
  const [filter, setFilter] = useState<FilterKey>(initialFilter);
  const [sourceFilter, setSourceFilter] = useState<SourceFilter>(initialSource);
  const [search, setSearch] = useState<string>(initialSearch);

  const refetch = useCallback(async (): Promise<void> => {
    try {
      const r = await api.listUnifiedDevices();
      setRows(r.devices);
      // If the user opened /devices without an explicit filter and there are
      // no pending approvals, show all devices automatically so approved
      // facility tablets are immediately visible instead of an empty table.
      if (!hasExplicitFilter && !autoAdjustedRef.current && r.devices.length > 0) {
        const pendingCount = r.devices.filter((d) => d.status === 'PENDING').length;
        if (pendingCount === 0) {
          setFilter('ALL');
        }
        autoAdjustedRef.current = true;
      }
      setErr(null);
    } catch (e) {
      setErr((e as Error).message ?? 'Failed to load devices');
    }
  }, [api, hasExplicitFilter]);

  useEffect(() => { void refetch(); }, [refetch]);

  // Keep URL in sync so filter state survives share/reload.
  useEffect(() => {
    const next = new URLSearchParams();
    if (filter !== 'PENDING') next.set('filter', filter);
    if (sourceFilter !== 'ALL') next.set('source', sourceFilter);
    if (search) next.set('q', search);
    setSearchParams(next, { replace: true });
  }, [filter, sourceFilter, search, setSearchParams]);

  const filtered = useMemo(() => {
    if (!rows) return [];
    const s = search.trim().toLowerCase();
    return rows.filter((r) => {
      if (filter !== 'ALL' && r.status !== filter) return false;
      if (sourceFilter !== 'ALL'
          && !r.sources.includes(sourceFilter)) return false;
      if (s) {
        const hay = [r.displayName, r.id, r.ip ?? '', r.mac ?? '',
                     r.userAgent ?? '', r.owner ?? '']
          .join(' ').toLowerCase();
        if (!hay.includes(s)) return false;
      }
      return true;
    });
  }, [rows, filter, sourceFilter, search]);

  const counts = useMemo(() => ({
    total: rows?.length ?? 0,
    pending: rows?.filter((r) => r.status === 'PENDING').length ?? 0,
    approved: rows?.filter((r) => r.status === 'APPROVED').length ?? 0,
    revoked: rows?.filter((r) =>
      r.status === 'REVOKED' || r.status === 'SUSPENDED').length ?? 0,
    fleet: rows?.filter((r) =>
      r.sources.includes('DHIS2_FLEET')).length ?? 0,
    lan: rows?.filter((r) =>
      r.sources.includes('LAN_CLIENT')).length ?? 0,
  }), [rows]);

  async function run(action: 'approve' | 'suspend' | 'revoke' | 'resetUnlock',
      id: string): Promise<void> {
    setBusy(id);
    try {
      if (action === 'approve') await api.approveDevice(id);
      if (action === 'suspend') await api.suspendDevice(id);
      if (action === 'revoke') await api.revokeDevice(id);
      if (action === 'resetUnlock') await api.resetDeviceUnlock(id);
      await refetch();
    } catch (e) {
      setErr((e as Error).message);
    } finally {
      setBusy(null);
      setConfirmAction(null);
    }
  }

  /* Paginated client-side slice — 25 rows per page by default.
   * Must be declared BEFORE the error / loading early-returns so
   * React sees the same hook call order on every render. */
  const paged = usePaged(filtered, 25);

  if (err && !rows) {
    return (
      <div className="ea-screen">
        <ErrorBlock title="Could not load devices" testId="devices-error">
          <div>{err}</div>
          <div style={{ marginTop: 10 }}>
            <button type="button" className="ea-btn ea-btn--primary ea-btn--sm"
                    data-test="devices-retry"
                    onClick={() => { void refetch(); }}>
              Retry
            </button>
          </div>
        </ErrorBlock>
      </div>
    );
  }
  if (!rows) return <LoadingBlock testId="devices-loading" />;

  return (
    <div className="ea-screen" data-test="devices-screen">
      <PageHeader
        title="Devices"
        subtitle={`${counts.total} total · ${counts.approved} approved · ${counts.pending} awaiting approval`}
        actions={
          <Link to="/devices/enrolment" className="ea-btn ea-btn--primary ea-btn--sm" data-test="devices-enrol-cta">
            Enrol a device
          </Link>
        }
      />

      <ApprovalPolicyPanel api={api} />

      <Panel title={`Devices (${filtered.length})`}
             action={
               <div className="ea-data-filterbar" role="group" aria-label="Filters">
                 <select className="ea-input ea-input--compact"
                         value={filter}
                         onChange={(e) => setFilter(e.target.value as FilterKey)}
                         data-test="devices-filter"
                         title="Filter devices by approval status">
                   <option value="PENDING">Needs approval ({counts.pending})</option>
                   <option value="APPROVED">Approved ({counts.approved})</option>
                   <option value="REVOKED">Revoked or suspended ({counts.revoked})</option>
                   <option value="ALL">All statuses ({counts.total})</option>
                 </select>
                 <select className="ea-input ea-input--compact"
                         value={sourceFilter}
                         onChange={(e) => setSourceFilter(e.target.value as SourceFilter)}
                         data-test="devices-source"
                         title="Filter devices by registry source">
                   <option value="ALL">All sources</option>
                   <option value="DHIS2_FLEET">DHIS2 fleet ({counts.fleet})</option>
                   <option value="LAN_CLIENT">Local network ({counts.lan})</option>
                 </select>
                 <input className="ea-input ea-input--compact" type="search"
                        value={search}
                        onChange={(e) => setSearch(e.target.value)}
                        placeholder="Search name, ID, IP, MAC…"
                        data-test="devices-search" />
               </div>
             }>
        {filtered.length === 0 ? (
          <p className="ea-text-muted"
             data-test="devices-empty"
             style={{ margin: 0 }}>
            {counts.total === 0
              ? <>No capture devices enrolled yet. <Link to="/devices/enrolment">Enrol your first tablet or phone →</Link></>
              : 'No devices match these filters.'}
          </p>
        ) : (
          <div className="ea-table-wrap">
            <table className="ea-table ea-table--dense ea-table--nowrap"
                   data-test="devices-table">
              <thead>
                <tr>
                  <th scope="col">Device</th>
                  <th scope="col" className="ea-col-w-110">Status</th>
                  <th scope="col" className="ea-col-w-90">Source</th>
                  <th scope="col" className="ea-col-w-140">Network</th>
                  <th scope="col" className="ea-col-w-110 ea-text-right">Last seen</th>
                  <th scope="col" className="ea-col-w-110 ea-text-right"
                      aria-label="Actions"></th>
                </tr>
              </thead>
              <tbody>
                {paged.rows.map((d) => (
                  <tr key={d.id}
                      data-test={`devices-row-${d.id}`}
                      data-status={d.status}>
                    <td title={d.id}>
                      <span className="ea-fw-medium">{d.displayName}</span>{' '}
                      <span className="ea-mono ea-text-muted ea-text-xs">
                        {d.id.slice(0, 8)}
                      </span>
                    </td>
                    <td>
                      <StatusChip status={d.status} />
                    </td>
                    <td>
                      {d.sources.map((s) => (
                        <span key={s}
                              data-test={`devices-source-chip-${s}`}
                              className="ea-chip ea-chip--info"
                              title={sourceLabel(s)}
                              style={{ marginRight: 4 }}>
                          {sourceShort(s)}
                        </span>
                      ))}
                    </td>
                    <td className="ea-mono ea-text-xs"
                        title={d.mac ?? ''}>
                      {d.ip ?? '—'}
                    </td>
                    <td className="ea-mono ea-text-xs ea-text-right">
                      {d.lastSeenAt ? fmtRel(d.lastSeenAt) : '—'}
                    </td>
                    <td className="ea-text-right">
                      <RowActions
                        device={d}
                        busy={busy === d.id}
                        onRun={(a) => setConfirmAction({
                          action: a,
                          id: d.fleetDeviceId ?? d.id,
                          name: d.displayName || d.id.slice(0, 8),
                        })} />
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
            <TablePager {...paged.pagerProps} />
          </div>
        )}
      </Panel>
      <Dialog
        open={confirmAction !== null}
        onClose={() => { if (!busy) setConfirmAction(null); }}
        title={confirmAction ? confirmTitle(confirmAction.action) : 'Confirm action'}
        testId="device-confirm-dialog"
        footer={confirmAction && (
          <>
            <button type="button" className="ea-btn ea-btn--ghost"
                    disabled={Boolean(busy)}
                    onClick={() => setConfirmAction(null)}>
              Cancel
            </button>
            <button type="button"
                    className={`ea-btn ${confirmAction.action === 'revoke' ? 'ea-btn--danger' : 'ea-btn--primary'}`}
                    disabled={Boolean(busy)}
                    data-test="device-confirm-submit"
                    onClick={() => { void run(confirmAction.action, confirmAction.id); }}>
              {busy ? 'Updating…' : confirmCta(confirmAction.action)}
            </button>
          </>
        )}
      >
        {confirmAction && (
          <p style={{ margin: 0 }}>
            {confirmBody(confirmAction.action, confirmAction.name)}
          </p>
        )}
      </Dialog>
    </div>
  );
}

type FilterKey = 'PENDING' | 'APPROVED' | 'REVOKED' | 'ALL';
type SourceFilter = 'ALL' | 'DHIS2_FLEET' | 'LAN_CLIENT';
type DeviceAction = 'approve' | 'suspend' | 'revoke' | 'resetUnlock';

function confirmTitle(action: DeviceAction): string {
  if (action === 'resetUnlock') return 'Reset device unlock?';
  return `${action[0].toUpperCase() + action.slice(1)} device?`;
}

function confirmCta(action: DeviceAction): string {
  if (action === 'resetUnlock') return 'Reset unlock';
  return action[0].toUpperCase() + action.slice(1);
}

function confirmBody(action: DeviceAction, name: string): string {
  switch (action) {
    case 'approve':
      return `Allow "${name}" to access DER and submit captured data.`;
    case 'suspend':
      return `Temporarily pause access for "${name}". You can re-approve it later.`;
    case 'revoke':
      return `Permanently revoke access for "${name}". The device will need to re-enrol.`;
    case 'resetUnlock':
      return `Clear the on-device PIN lockout counter for "${name}". `
           + `The handheld picks this up on its next poll and lets the operator try again.`;
  }
}

function StatusChip({ status }:
  { status: edgeApi.UnifiedDevice['status'] }): JSX.Element {
  const tone =
    status === 'APPROVED' ? 'success' :
    status === 'PENDING' ? 'warning' :
    'danger';
  const label =
    status === 'APPROVED' ? 'Approved' :
    status === 'PENDING' ? 'Needs approval' :
    status === 'SUSPENDED' ? 'Suspended' :
    'Revoked';
  return (
    <span className={`ea-chip ea-chip--${tone}`}
          data-test={`devices-status-${status}`}>
      {label}
    </span>
  );
}

function RowActions(
  { device, busy, onRun }: {
    device: edgeApi.UnifiedDevice;
    busy: boolean;
    onRun: (a: DeviceAction) => void;
  },
): JSX.Element {
  /* Phase-4B: replaced the bespoke "Actions ▾" dropdown with the
   * shared `RowMenu` kebab so every table in the admin UI uses the
   * same context-menu pattern (⋮ trigger + aligned panel). The
   * per-item `data-test` IDs that existed on the old buttons
   * (devices-approve-{id} / devices-suspend-{id} / devices-revoke-{id}
   * / devices-reapprove-{id}) are carried forward via the
   * `dataTest` prop added to `RowMenuItem`. */
  const inFleet = device.sources.includes('DHIS2_FLEET');
  const items: RowMenuItem[] = [];
  if (inFleet && device.status === 'PENDING') {
    items.push({
      label: 'Approve',
      onSelect: () => onRun('approve'),
      dataTest: `devices-approve-${device.id}`,
      disabled: busy,
    });
  }
  if (inFleet && device.status === 'APPROVED') {
    items.push({
      label: 'Suspend',
      onSelect: () => onRun('suspend'),
      dataTest: `devices-suspend-${device.id}`,
      disabled: busy,
    });
  }
  if (inFleet && device.status === 'SUSPENDED') {
    items.push({
      label: 'Reapprove',
      onSelect: () => onRun('approve'),
      dataTest: `devices-reapprove-${device.id}`,
      disabled: busy,
    });
  }
  if (inFleet && device.status === 'APPROVED') {
    // PR-D2: admin clears a native-client PIN lockout from the
    // server so a locked-out CHW doesn't have to wait out the
    // 10-minute cooldown. No-op for devices in other states.
    items.push({
      label: 'Reset device unlock',
      onSelect: () => onRun('resetUnlock'),
      dataTest: `devices-reset-unlock-${device.id}`,
      disabled: busy,
    });
  }
  if (inFleet && device.status !== 'REVOKED') {
    items.push({
      label: 'Revoke',
      danger: true,
      onSelect: () => onRun('revoke'),
      dataTest: `devices-revoke-${device.id}`,
      disabled: busy,
    });
  }
  if (inFleet) {
    items.push({
      label: 'Open details',
      to: `/devices/${device.id}`,
      dataTest: `devices-details-${device.id}`,
    });
  }

  if (items.length === 0) {
    return <span className="ea-empty-cell">—</span>;
  }

  return <RowMenu items={items} />;
}

function sourceLabel(s: edgeApi.DeviceSource): string {
  return s === 'DHIS2_FLEET'
      ? 'Enrolled device (registered with DER via bearer token)'
      : 'Local-network client (seen on the access point)';
}
function sourceShort(s: edgeApi.DeviceSource): string {
  return s === 'DHIS2_FLEET' ? 'Fleet' : 'LAN';
}
function fmtRel(iso: string): string {
  const then = new Date(iso).getTime();
  const now = Date.now();
  const diff = now - then;
  if (diff < 60_000) return 'just now';
  if (diff < 3_600_000) return `${Math.floor(diff / 60_000)} min ago`;
  if (diff < 86_400_000) return `${Math.floor(diff / 3_600_000)} h ago`;
  if (diff < 7 * 86_400_000) return `${Math.floor(diff / 86_400_000)} d ago`;
  return new Date(iso).toLocaleDateString();
}

function ApprovalPolicyPanel({ api }: {
  api: Pick<typeof edgeApi,
    'getDeviceApprovalPolicy' | 'setDeviceApprovalPolicy'>;
}): JSX.Element | null {
  const [required, setRequired] = useState<boolean | null>(null);
  const [busy, setBusy] = useState(false);
  const [confirmOpen, setConfirmOpen] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  useEffect(() => {
    api.getDeviceApprovalPolicy()
      .then((r) => setRequired(r.required))
      .catch((e) => setErr((e as Error).message));
  }, [api]);
  const confirmToggle = useCallback(async () => {
    if (required === null) return;
    setBusy(true); setErr(null);
    try {
      const r = await api.setDeviceApprovalPolicy(!required);
      setRequired(r.required);
      setConfirmOpen(false);
    } catch (e) {
      setErr((e as Error).message);
    } finally {
      setBusy(false);
    }
  }, [api, required]);
  if (required === null && !err) return null;
  const nextLabel = required ? 'Permissive' : 'Strict';
  return (
    <>
      <div className="ea-info-strip" data-test="approval-policy-strip">
        <span className="ea-info-strip-label">Approval policy</span>
        <strong data-test="approval-policy-state"
                className={'ea-info-strip-value'
                  + (required ? '' : ' ea-info-strip-value--muted')}>
          {required ? 'Strict' : 'Permissive'}
        </strong>
        <span className="ea-info-strip-desc">
          {required
            ? 'Only approved devices can submit data.'
            : 'Any enrolled device can submit data — approval is advisory only.'}
        </span>
        <button type="button"
                className="ea-btn ea-btn--sm ea-btn--ghost"
                onClick={() => setConfirmOpen(true)}
                disabled={busy || required === null}
                data-test="approval-policy-toggle">
          {busy ? 'Saving…' : required ? 'Switch to permissive' : 'Switch to strict'}
        </button>
        {err && <span className="ea-info-strip-err">{err}</span>}
      </div>
      <Dialog
        open={confirmOpen}
        onClose={() => { if (!busy) setConfirmOpen(false); }}
        title={`Switch device approval to ${nextLabel.toLowerCase()} mode?`}
        testId="approval-policy-dialog"
        footer={
          <>
            <button type="button" className="ea-btn ea-btn--ghost"
                    disabled={busy} onClick={() => setConfirmOpen(false)}>
              Cancel
            </button>
            <button type="button" className="ea-btn ea-btn--primary"
                    disabled={busy}
                    data-test="approval-policy-confirm"
                    onClick={() => { void confirmToggle(); }}>
              {busy ? 'Updating…' : `Switch to ${nextLabel.toLowerCase()}`}
            </button>
          </>
        }
      >
        <p style={{ margin: 0 }}>
          {required
            ? 'In permissive mode, newly enrolled tablets and phones can submit data immediately without waiting for administrator approval.'
            : 'In strict mode, newly enrolled tablets and phones must be approved by an administrator before they can submit facility data.'}
        </p>
      </Dialog>
    </>
  );
}
