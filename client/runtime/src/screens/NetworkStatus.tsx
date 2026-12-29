import { useCallback, useEffect, useState } from 'react';
import {
  Button,
  Card,
  DataTable,
  DataTableBody,
  DataTableCell,
  DataTableColumnHeader,
  DataTableHead,
  DataTableRow,
  NoticeBox,
} from '@dhis2/ui';
import * as edgeApi from '../api/edgeApi';
import type {
  AccessPointStatus,
  NetworkInterface,
  NetworkStatus as NetStatus,
} from '../api/edgeApi';
import { EmptyBlock, ErrorBlock, LoadingBlock } from '../components/ScreenStates';
import { humanizeKey } from './screenFormatters';

export interface NetworkStatusProps {
  readonly api?: Pick<
    typeof edgeApi,
    'networkStatus' | 'listNetworkInterfaces' | 'networkAccessPoint'
  >;
}

function pickString(v: unknown): string {
  if (v === null || v === undefined) return '—';
  if (typeof v === 'string' || typeof v === 'number' || typeof v === 'boolean') {
    return String(v);
  }
  return '—';
}

function renderHumanValue(key: string, v: unknown): JSX.Element {
  if (typeof v === 'boolean') {
    const positiveLabel = key === 'running'
      ? 'Running'
      : key.toLowerCase().includes('online')
        ? 'Online'
        : 'Yes';
    const negativeLabel = key === 'running'
      ? 'Stopped'
      : key.toLowerCase().includes('online')
        ? 'Offline'
        : 'No';
    return (
      <span className={`der-pill ${v ? 'der-pill--ok' : 'der-pill--danger'}`}>
        {v ? positiveLabel : negativeLabel}
      </span>
    );
  }
  const text = pickString(v);
  if (key === 'ssid' || key === 'ipv4' || key === 'hostname' || key === 'mdnsName') {
    return <code className="der-code-chip">{text}</code>;
  }
  return <span>{text}</span>;
}

function interfaceStateTone(stateText: string): 'ok' | 'danger' | 'neutral' {
  const low = stateText.toLowerCase();
  if (low === 'up' || low === 'connected' || low === 'running') return 'ok';
  if (low === 'down' || low === 'disconnected' || low === 'error') return 'danger';
  return 'neutral';
}

/**
 * Device-client Module → Network status.
 * Production operator dashboard onto the edge appliance's WAN/LAN summary,
 * facility Wi-Fi Access Point, and physical/virtual network interfaces.
 */
export function NetworkStatus(
  { api = edgeApi }: NetworkStatusProps = {},
): JSX.Element {
  const [status, setStatus] = useState<NetStatus | null>(null);
  const [ifaces, setIfaces] = useState<NetworkInterface[] | null>(null);
  const [ap, setAp] = useState<AccessPointStatus | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [refreshing, setRefreshing] = useState(false);

  const load = useCallback(async (isRefresh = false): Promise<void> => {
    if (isRefresh) setRefreshing(true);
    setError(null);
    try {
      const [s, iResp, a] = await Promise.all([
        api.networkStatus(),
        api.listNetworkInterfaces(),
        api.networkAccessPoint(),
      ]);
      setStatus(s);
      setIfaces(iResp.interfaces);
      setAp(a);
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      if (isRefresh) setRefreshing(false);
    }
  }, [api]);

  useEffect(() => {
    let cancelled = false;
    (async () => {
      try {
        const [s, iResp, a] = await Promise.all([
          api.networkStatus(),
          api.listNetworkInterfaces(),
          api.networkAccessPoint(),
        ]);
        if (!cancelled) {
          setStatus(s);
          setIfaces(iResp.interfaces);
          setAp(a);
        }
      } catch (err) {
        if (!cancelled) setError(err instanceof Error ? err.message : String(err));
      }
    })().catch(() => undefined);
    return () => { cancelled = true; };
  }, [api]);

  if (error) {
    return (
      <div className="der-module-status der-pro-page">
        <ErrorBlock title="Could not load network status" testId="network-status-error">
          {error}
        </ErrorBlock>
        <div>
          <Button secondary onClick={() => { void load(true); }}>
            Retry
          </Button>
        </div>
      </div>
    );
  }
  if (status === null || ifaces === null || ap === null) {
    return <LoadingBlock testId="network-status-loading" />;
  }

  const statusEntries = Object.entries(status).filter(
    ([, v]) => v !== null && v !== undefined && typeof v !== 'object',
  );
  const apEntries = Object.entries(ap).filter(
    ([, v]) => v !== null && v !== undefined && typeof v !== 'object',
  );

  const upCount = ifaces.filter((i) => interfaceStateTone(pickString(i.state)) === 'ok').length;
  const wanVal = (status as Record<string, unknown>).wanOnline;
  const lanVal = (status as Record<string, unknown>).lanOnline;
  const modeVal = (status as Record<string, unknown>).mode;
  const apRunning = (ap as Record<string, unknown>).running;
  const apSsid = (ap as Record<string, unknown>).ssid;

  const bannerTone = wanVal === false && lanVal === true
    ? 'warn'
    : wanVal === false && lanVal === false
      ? 'danger'
      : 'ok';
  const bannerTitle = wanVal === false && lanVal === true
    ? 'Facility LAN active — WAN uplink offline'
    : wanVal === false && lanVal === false
      ? 'Edge network links down'
      : 'Edge appliance network operational';
  const bannerDesc = wanVal === false && lanVal === true
    ? 'Local facility devices can reach this DER appliance and share workflows; central sync will resume when WAN returns.'
    : 'Review active uplink status, facility Wi-Fi access point settings, and physical interfaces below.';

  return (
    <div className="der-module-status der-pro-page">
      <header className="der-pro-header">
        <div className="der-pro-header__text">
          <h1 className="der-pro-header__title" data-test="network-status-heading">Network</h1>
          <p className="der-pro-header__sub">
            Live view of the edge appliance&apos;s network posture — WAN/LAN uplinks, local
            facility Wi-Fi access point, and network interfaces.
          </p>
        </div>
        <div className="der-pro-header__actions">
          <Button
            secondary
            small
            disabled={refreshing}
            onClick={() => { void load(true); }}
          >
            {refreshing ? 'Refreshing…' : 'Refresh'}
          </Button>
        </div>
      </header>

      <section
        className={`der-status-banner der-status-banner--${bannerTone}`}
        aria-label="Edge network health"
      >
        <div className="der-status-banner__lead">
          <span className="der-status-banner__dot" aria-hidden="true" />
          <div>
            <p className="der-status-banner__title">{bannerTitle}</p>
            <p className="der-status-banner__desc">{bannerDesc}</p>
          </div>
        </div>
        <span className={`der-pill der-pill--${bannerTone}`}>
          {upCount} / {ifaces.length} interfaces up
        </span>
      </section>

      <section className="der-kpi-grid" aria-label="Network summary metrics">
        <div className="der-kpi-card">
          <span className="der-kpi-card__label">Operating mode</span>
          <div className="der-kpi-card__value">
            {typeof modeVal === 'string' ? modeVal : 'Standard'}
          </div>
          <span className="der-kpi-card__hint">Edge network routing posture</span>
        </div>

        <div className={`der-kpi-card ${wanVal === false ? 'der-kpi-card--warn' : wanVal === true ? 'der-kpi-card--ok' : 'der-kpi-card--neutral'}`}>
          <span className="der-kpi-card__label">WAN / LAN</span>
          <div className="der-kpi-card__value" style={{ fontSize: 15 }}>
            {typeof wanVal === 'boolean' && (
              <span className={`der-pill ${wanVal ? 'der-pill--ok' : 'der-pill--danger'}`}>
                WAN {wanVal ? 'Online' : 'Offline'}
              </span>
            )}
            {typeof lanVal === 'boolean' && (
              <span className={`der-pill ${lanVal ? 'der-pill--ok' : 'der-pill--danger'}`}>
                LAN {lanVal ? 'Online' : 'Offline'}
              </span>
            )}
            {typeof wanVal !== 'boolean' && typeof lanVal !== 'boolean' && '—'}
          </div>
          <span className="der-kpi-card__hint">Upstream internet vs local clinic network</span>
        </div>

        <div className={`der-kpi-card ${apRunning === true ? 'der-kpi-card--ok' : apRunning === false ? 'der-kpi-card--warn' : 'der-kpi-card--neutral'}`}>
          <span className="der-kpi-card__label">Facility Wi-Fi AP</span>
          <div className="der-kpi-card__value" style={{ fontSize: 17 }}>
            {typeof apSsid === 'string' && apSsid ? apSsid : (apEntries.length === 0 ? 'Not configured' : 'Configured')}
          </div>
          <span className="der-kpi-card__hint">
            {apRunning === true
              ? 'Broadcasting to capture devices'
              : apRunning === false
                ? 'Access point is stopped'
                : 'Managed in Admin Console'}
          </span>
        </div>

        <div className={`der-kpi-card ${upCount > 0 ? 'der-kpi-card--accent' : 'der-kpi-card--neutral'}`}>
          <span className="der-kpi-card__label">Interfaces</span>
          <div className="der-kpi-card__value">
            {upCount} <span style={{ fontSize: 14, fontWeight: 500, color: 'var(--der-ink-500)' }}>/ {ifaces.length} up</span>
          </div>
          <span className="der-kpi-card__hint">Active physical &amp; wireless adapters</span>
        </div>
      </section>

      <div className="der-grid-2">
        <Card dataTest="network-status-summary">
          <div className="der-panel">
            <div className="der-panel__head">
              <div>
                <h2 className="der-panel__title">Network summary</h2>
                <p className="der-panel__subtitle">
                  Current connectivity and routing indicators reported by the edge host.
                </p>
              </div>
            </div>
            {statusEntries.length === 0 ? (
              <p data-test="network-status-empty" style={{ margin: 0, color: 'var(--der-ink-500)' }}>
                No network summary available.
              </p>
            ) : (
              <dl className="der-kv-list">
                {statusEntries.map(([k, v]) => (
                  <div key={k} className="der-kv-row" data-test={`network-status-${k}`}>
                    <dt>{humanizeKey(k)}</dt>
                    <dd>{renderHumanValue(k, v)}</dd>
                  </div>
                ))}
              </dl>
            )}
          </div>
        </Card>

        <Card dataTest="network-status-ap">
          <div className="der-panel">
            <div className="der-panel__head">
              <div>
                <h2 className="der-panel__title">Facility Wi-Fi access point</h2>
                <p className="der-panel__subtitle">
                  Local wireless hotspot used by clinic tablets and workstations.
                </p>
              </div>
              {typeof apRunning === 'boolean' && (
                <span className={`der-pill ${apRunning ? 'der-pill--ok' : 'der-pill--danger'}`}>
                  {apRunning ? 'Running' : 'Stopped'}
                </span>
              )}
            </div>
            {apEntries.length === 0 ? (
              <p data-test="network-ap-empty" style={{ margin: 0, color: 'var(--der-ink-500)' }}>
                Access-point not configured.
              </p>
            ) : (
              <dl className="der-kv-list">
                {apEntries.map(([k, v]) => (
                  <div key={k} className="der-kv-row" data-test={`network-ap-${k}`}>
                    <dt>{humanizeKey(k)}</dt>
                    <dd>{renderHumanValue(k, v)}</dd>
                  </div>
                ))}
              </dl>
            )}
          </div>
        </Card>
      </div>

      <Card dataTest="network-status-ifaces">
        <div className="der-panel">
          <div className="der-panel__head">
            <div>
              <h2 className="der-panel__title">Network interfaces</h2>
              <p className="der-panel__subtitle">
                Physical Ethernet, Wi-Fi, and VPN adapters detected on the edge appliance.
              </p>
            </div>
            <span className="der-pill der-pill--neutral">
              {ifaces.length} {ifaces.length === 1 ? 'adapter' : 'adapters'}
            </span>
          </div>
          {ifaces.length === 0 ? (
            <EmptyBlock title="No interfaces" testId="network-ifaces-empty">
              The edge reports no network interfaces.
            </EmptyBlock>
          ) : (
            <DataTable>
              <DataTableHead>
                <DataTableRow>
                  <DataTableColumnHeader>Name</DataTableColumnHeader>
                  <DataTableColumnHeader>State</DataTableColumnHeader>
                  <DataTableColumnHeader>Purpose</DataTableColumnHeader>
                  <DataTableColumnHeader>IPv4</DataTableColumnHeader>
                  <DataTableColumnHeader>MAC</DataTableColumnHeader>
                </DataTableRow>
              </DataTableHead>
              <DataTableBody>
                {ifaces.map((i) => {
                  const stateText = pickString(i.state);
                  const purposeText = pickString(i.purpose);
                  const ipv4Text = pickString(i.ipv4);
                  const macText = pickString(i.mac);
                  const stateTone = interfaceStateTone(stateText);
                  return (
                    <DataTableRow key={i.name} dataTest={`network-iface-${i.name}`}>
                      <DataTableCell>
                        <code className="der-code-chip">{i.name}</code>
                      </DataTableCell>
                      <DataTableCell>
                        {stateText === '—'
                          ? '—'
                          : <span className={`der-pill der-pill--${stateTone}`}>{stateText}</span>}
                      </DataTableCell>
                      <DataTableCell>
                        {purposeText === '—'
                          ? '—'
                          : <span className="der-pill der-pill--info">{purposeText}</span>}
                      </DataTableCell>
                      <DataTableCell>
                        {ipv4Text === '—' ? '—' : <code className="der-code-chip">{ipv4Text}</code>}
                      </DataTableCell>
                      <DataTableCell>
                        {macText === '—' ? '—' : <code className="der-code-chip">{macText}</code>}
                      </DataTableCell>
                    </DataTableRow>
                  );
                })}
              </DataTableBody>
            </DataTable>
          )}
        </div>
      </Card>

      <NoticeBox title="Read-only operator view">
        Interface configuration, Wi-Fi passphrase rotation, firewall rules, and peer mesh
        administration are managed in the Admin Console (<code>/admin</code>).
      </NoticeBox>
    </div>
  );
}
