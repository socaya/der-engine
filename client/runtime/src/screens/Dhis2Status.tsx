import { useCallback, useEffect, useState } from 'react';
import { Button, Card, NoticeBox, Tag } from '@dhis2/ui';
import * as edgeApi from '../api/edgeApi';
import type { CompatSnapshot, Dhis2PingSnapshot } from '../api/edgeApi';
import { ErrorBlock, LoadingBlock } from '../components/ScreenStates';
import {
  describeLatency,
  formatReadableDateTime,
  formatRelativeTime,
} from './screenFormatters';

export interface Dhis2StatusProps {
  readonly api?: Pick<typeof edgeApi, 'dhis2Ping' | 'dhis2Compat'>;
}

function statusTag(s: string): JSX.Element {
  if (s === 'COMPATIBLE' || s === 'OK' || s === 'UP') return <Tag positive>{s}</Tag>;
  if (s === 'DEGRADED' || s === 'WARNING') return <Tag neutral>{s}</Tag>;
  return <Tag negative>{s}</Tag>;
}

/**
 * Device-client Module → DHIS2 status.
 * Production operator dashboard onto central DHIS2 reachability, latency,
 * version parity, and compatibility status (read-only; connection settings
 * stay in the Admin Console).
 */
export function Dhis2Status({ api = edgeApi }: Dhis2StatusProps = {}): JSX.Element {
  const [ping, setPing] = useState<Dhis2PingSnapshot | null>(null);
  const [compat, setCompat] = useState<CompatSnapshot | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [refreshing, setRefreshing] = useState(false);

  const load = useCallback(async (isRefresh = false): Promise<void> => {
    if (isRefresh) setRefreshing(true);
    setError(null);
    try {
      const [p, c] = await Promise.all([api.dhis2Ping(), api.dhis2Compat()]);
      setPing(p);
      setCompat(c);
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
        const [p, c] = await Promise.all([api.dhis2Ping(), api.dhis2Compat()]);
        if (!cancelled) {
          setPing(p);
          setCompat(c);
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
        <ErrorBlock title="Could not load DHIS2 status" testId="dhis2-status-error">
          {error}
        </ErrorBlock>
        <div>
          <Button secondary onClick={() => { void load(true); }}>
            Retry probe
          </Button>
        </div>
      </div>
    );
  }
  if (!ping || !compat) {
    return <LoadingBlock testId="dhis2-status-loading" />;
  }

  const compatOk = compat.status === 'COMPATIBLE' || compat.status === 'OK' || compat.status === 'UP';
  const compatWarn = compat.status === 'DEGRADED' || compat.status === 'WARNING';
  const overallTone = !ping.reachable
    ? 'danger'
    : compatOk
      ? 'ok'
      : compatWarn
        ? 'warn'
        : 'danger';
  const overallTitle = !ping.reachable
    ? 'Central DHIS2 is currently unreachable — Edge offline mode active'
    : compatOk
      ? 'Connected to Central DHIS2 — Sync & compatibility healthy'
      : compatWarn
        ? 'Connected to Central DHIS2 — Compatibility degraded'
        : 'Central DHIS2 compatibility issue detected';
  const overallDesc = !ping.reachable
    ? 'You can continue capturing aggregate, event, and tracker data locally. Queued changes will synchronise automatically when central connectivity returns.'
    : compatOk
      ? 'This edge appliance is communicating normally with the paired central DHIS2 instance.'
      : 'Central DHIS2 is reachable, but schema or version differences were detected. Review details below or contact an administrator.';

  const latencyInfo = describeLatency(ping.latencyMs);
  const versionMatch = compat.pinnedVersion && compat.observedVersion
    ? compat.pinnedVersion === compat.observedVersion
    : null;
  const probedRel = formatRelativeTime(ping.probedAt);

  return (
    <div className="der-module-status der-pro-page">
      <header className="der-pro-header">
        <div className="der-pro-header__text">
          <h1 className="der-pro-header__title" data-test="dhis2-status-heading">DHIS2</h1>
          <p className="der-pro-header__sub">
            Live reachability, round-trip latency, and version compatibility for the central
            DHIS2 instance paired with this edge appliance.
          </p>
        </div>
        <div className="der-pro-header__actions">
          <Button
            secondary
            small
            disabled={refreshing}
            onClick={() => { void load(true); }}
          >
            {refreshing ? 'Checking…' : 'Check connection'}
          </Button>
        </div>
      </header>

      <section
        className={`der-status-banner der-status-banner--${overallTone}`}
        aria-label="Central DHIS2 overall status"
      >
        <div className="der-status-banner__lead">
          <span className="der-status-banner__dot" aria-hidden="true" />
          <div>
            <p className="der-status-banner__title">{overallTitle}</p>
            <p className="der-status-banner__desc">{overallDesc}</p>
          </div>
        </div>
        <span className={`der-pill der-pill--${overallTone}`}>
          {ping.reachable ? 'Online' : 'Offline'}
        </span>
      </section>

      <section className="der-kpi-grid" aria-label="DHIS2 key metrics">
        <div className={`der-kpi-card ${ping.reachable ? 'der-kpi-card--ok' : 'der-kpi-card--danger'}`}>
          <span className="der-kpi-card__label">Central reachability</span>
          <div className="der-kpi-card__value">
            {ping.reachable ? 'Reachable' : 'Unreachable'}
          </div>
          <span className="der-kpi-card__hint">
            {probedRel ? `Last checked ${probedRel}` : formatReadableDateTime(ping.probedAt)}
          </span>
        </div>

        <div className={`der-kpi-card der-kpi-card--${ping.reachable ? latencyInfo.tone : 'neutral'}`}>
          <span className="der-kpi-card__label">Round-trip latency</span>
          <div className="der-kpi-card__value">
            <span>{ping.latencyMs} ms</span>
          </div>
          <span className="der-kpi-card__hint">
            {ping.reachable ? `${latencyInfo.label} response time` : 'Measured on last probe'}
          </span>
        </div>

        <div className={`der-kpi-card ${compatOk ? 'der-kpi-card--ok' : compatWarn ? 'der-kpi-card--warn' : 'der-kpi-card--danger'}`}>
          <span className="der-kpi-card__label">Compatibility</span>
          <div className="der-kpi-card__value">
            {compat.status}
          </div>
          <span className="der-kpi-card__hint">
            {versionMatch === true
              ? 'Observed version matches pinned profile'
              : versionMatch === false
                ? `Pinned ${compat.pinnedVersion} vs observed ${compat.observedVersion}`
                : 'Profile check recorded by edge server'}
          </span>
        </div>

        <div className="der-kpi-card der-kpi-card--accent">
          <span className="der-kpi-card__label">Central version</span>
          <div className="der-kpi-card__value">
            {ping.observedVersion ?? compat.observedVersion ?? '—'}
          </div>
          <span className="der-kpi-card__hint">
            Pinned target: {compat.pinnedVersion ?? 'Auto-detected'}
          </span>
        </div>
      </section>

      <div className="der-grid-2">
        <Card dataTest="dhis2-status-ping">
          <div className="der-panel">
            <div className="der-panel__head">
              <div>
                <h2 className="der-panel__title">Central reachability</h2>
                <p className="der-panel__subtitle">
                  Live probe from DER Server to the configured central DHIS2 endpoint.
                </p>
              </div>
              {ping.reachable
                ? <Tag positive dataTest="dhis2-ping-ok">Yes</Tag>
                : <Tag negative dataTest="dhis2-ping-fail">No</Tag>}
            </div>

            {ping.message && (
              <NoticeBox
                warning={ping.reachable}
                error={!ping.reachable}
                title="Probe note"
              >
                <span data-test="dhis2-ping-message">{ping.message}</span>
              </NoticeBox>
            )}

            <dl className="der-kv-list">
              <div className="der-kv-row">
                <dt>Reachable</dt>
                <dd>{ping.reachable ? 'Connected to central DHIS2' : 'Unable to reach central DHIS2'}</dd>
              </div>
              <div className="der-kv-row">
                <dt>Observed version</dt>
                <dd data-test="dhis2-ping-version">
                  <code className="der-code-chip">{ping.observedVersion ?? '—'}</code>
                </dd>
              </div>
              <div className="der-kv-row">
                <dt>Latency</dt>
                <dd data-test="dhis2-ping-latency">
                  <span>{ping.latencyMs} ms</span>
                  {ping.reachable && (
                    <span className={`der-pill der-pill--${latencyInfo.tone}`}>
                      {latencyInfo.label}
                    </span>
                  )}
                </dd>
              </div>
              <div className="der-kv-row">
                <dt>Probed at</dt>
                <dd>
                  <span>{formatReadableDateTime(ping.probedAt)}</span>
                  <span className="der-kv-sub">{ping.probedAt}</span>
                </dd>
              </div>
            </dl>
          </div>
        </Card>

        <Card dataTest="dhis2-status-compat">
          <div className="der-panel">
            <div className="der-panel__head">
              <div>
                <h2 className="der-panel__title">Compatibility profile</h2>
                <p className="der-panel__subtitle">
                  API contract verification between DER Server and central DHIS2.
                </p>
              </div>
              <span data-test="dhis2-compat-status">{statusTag(compat.status)}</span>
            </div>

            {compat.message && (
              <NoticeBox
                warning={compatWarn}
                error={!compatOk && !compatWarn}
                title="Compatibility diagnostic"
              >
                <span data-test="dhis2-compat-message">{compat.message}</span>
              </NoticeBox>
            )}

            <dl className="der-kv-list">
              <div className="der-kv-row">
                <dt>Pinned version</dt>
                <dd data-test="dhis2-compat-pin">
                  <code className="der-code-chip">{compat.pinnedVersion ?? '—'}</code>
                </dd>
              </div>
              <div className="der-kv-row">
                <dt>Observed version</dt>
                <dd data-test="dhis2-compat-observed">
                  <code className="der-code-chip">{compat.observedVersion ?? '—'}</code>
                </dd>
              </div>
              <div className="der-kv-row">
                <dt>Revision</dt>
                <dd>
                  {compat.revision
                    ? <code className="der-code-chip">{compat.revision}</code>
                    : '—'}
                </dd>
              </div>
              <div className="der-kv-row">
                <dt>Build time</dt>
                <dd>{compat.buildTime ? formatReadableDateTime(compat.buildTime) : '—'}</dd>
              </div>
            </dl>
          </div>
        </Card>
      </div>

      <NoticeBox title="Read-only operator view">
        Central connection URL, credentials, and compatibility profile refreshes are managed
        by facility administrators in the Admin Console (<code>/admin</code>).
      </NoticeBox>
    </div>
  );
}
