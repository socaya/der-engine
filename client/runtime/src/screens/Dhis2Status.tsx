import { useCallback, useEffect, useState } from 'react';
import { Button, NoticeBox } from '@dhis2/ui';
import * as edgeApi from '../api/edgeApi';
import type { CompatSnapshot, Dhis2PingSnapshot } from '../api/edgeApi';
import { ErrorBlock, LoadingBlock } from '../components/ScreenStates';
import {
  describeLatency,
  formatReadableDateTime,
} from './screenFormatters';

export interface Dhis2StatusProps {
  readonly api?: Pick<typeof edgeApi, 'dhis2Ping' | 'dhis2Compat'>;
}

type Dhis2Tab = 'reachability' | 'compat';

function statusText(s: string): JSX.Element {
  if (s === 'COMPATIBLE' || s === 'OK' || s === 'UP') {
    return <span className="der-pill der-pill--ok">{s}</span>;
  }
  if (s === 'DEGRADED' || s === 'WARNING') {
    return <span className="der-pill der-pill--warn">{s}</span>;
  }
  return <span className="der-pill der-pill--danger">{s}</span>;
}

export function Dhis2Status({ api = edgeApi }: Dhis2StatusProps = {}): JSX.Element {
  const [ping, setPing] = useState<Dhis2PingSnapshot | null>(null);
  const [compat, setCompat] = useState<CompatSnapshot | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [refreshing, setRefreshing] = useState(false);
  const [tab, setTab] = useState<Dhis2Tab>('reachability');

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
  const latencyInfo = describeLatency(ping.latencyMs);

  return (
    <div className="der-module-status der-pro-page">
      <header className="der-pro-header">
        <div className="der-pro-header__text">
          <div className="der-pro-header__title-row">
            <h1 className="der-pro-header__title" data-test="dhis2-status-heading">DHIS2</h1>
            <span className={`der-pill ${ping.reachable ? 'der-pill--ok' : 'der-pill--danger'}`}>
              {ping.reachable ? 'Online' : 'Offline'}
            </span>
          </div>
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

      <nav className="der-tabs" role="tablist" aria-label="DHIS2 status sections">
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'reachability'}
          data-test="dhis2-tab-reachability"
          className={`der-tab${tab === 'reachability' ? ' der-tab--active' : ''}`}
          onClick={() => setTab('reachability')}
        >
          Reachability
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'compat'}
          data-test="dhis2-tab-compat"
          className={`der-tab${tab === 'compat' ? ' der-tab--active' : ''}`}
          onClick={() => setTab('compat')}
        >
          Compatibility
        </button>
      </nav>

      {tab === 'reachability' && (
        <section className="der-panel" data-test="dhis2-status-ping">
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
              <dt>Status</dt>
              <dd>
                {ping.reachable
                  ? <span className="der-pill der-pill--ok" data-test="dhis2-ping-ok">Reachable</span>
                  : <span className="der-pill der-pill--danger" data-test="dhis2-ping-fail">Unreachable</span>}
              </dd>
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
              </dd>
            </div>
          </dl>
        </section>
      )}

      {tab === 'compat' && (
        <section className="der-panel" data-test="dhis2-status-compat">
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
              <dt>Status</dt>
              <dd data-test="dhis2-compat-status">{statusText(compat.status)}</dd>
            </div>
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
        </section>
      )}
    </div>
  );
}
