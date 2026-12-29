import { useCallback, useEffect, useState } from 'react';
import { Link, useLocation, useParams } from 'react-router-dom';
import { Button, CircularLoader, NoticeBox } from '@dhis2/ui';
import * as edgeApi from '../api/edgeApi';
import type { ActivityEntry } from '../api/edgeApi';
import {
  formatEventType,
  formatReadableDateTime,
  formatRelativeTime,
  humanizeKey,
} from './screenFormatters';

export interface RecentWorkDetailProps {
  readonly api?: Pick<typeof edgeApi, 'recentActivityDetail'>;
}

function outcomeClass(outcome: string): string {
  const up = outcome.toUpperCase();
  if (up === 'SUCCESS' || up === 'OK' || up === 'ALLOWED' || up === 'SYNCED' || up === 'COMPLETED') {
    return 'der-pill der-pill--ok';
  }
  if (up === 'PENDING' || up === 'OPEN' || up === 'AWAITING' || up === 'ACTIVE' || up === 'REVIEW') {
    return 'der-pill der-pill--warn';
  }
  if (up === 'DENIED' || up === 'FAILURE' || up === 'FAILED' || up === 'ERROR' || up === 'REJECTED') {
    return 'der-pill der-pill--danger';
  }
  return 'der-pill der-pill--neutral';
}

function formatScalar(v: unknown): string {
  if (v === null || v === undefined) return '—';
  if (typeof v === 'string' || typeof v === 'number' || typeof v === 'boolean') {
    return String(v);
  }
  try {
    return JSON.stringify(v);
  } catch {
    return '—';
  }
}

/**
 * Full-width soft editorial detail page for a single Recent Work log entry
 * (/recent/:id). Loads full record context from DER Server and falls back
 * gracefully to router state if viewed offline.
 */
export function RecentWorkDetail({ api = edgeApi }: RecentWorkDetailProps = {}): JSX.Element {
  const { id = '' } = useParams<{ id: string }>();
  const location = useLocation();
  const initial = (location.state as { entry?: ActivityEntry } | null)?.entry ?? null;

  const [entry, setEntry] = useState<ActivityEntry | null>(initial);
  const [loading, setLoading] = useState(initial === null);
  const [refreshing, setRefreshing] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(async (isRefresh = false): Promise<void> => {
    if (!id) return;
    if (isRefresh) setRefreshing(true);
    setError(null);
    try {
      const resp = await api.recentActivityDetail(id);
      setEntry(resp.entry);
    } catch (err) {
      if (!initial || isRefresh) {
        setError(err instanceof Error ? err.message : String(err));
      }
    } finally {
      setLoading(false);
      if (isRefresh) setRefreshing(false);
    }
  }, [api, id, initial]);

  useEffect(() => {
    void load(false);
  }, [load]);

  if (loading) {
    return <div className="der-centered"><CircularLoader small /></div>;
  }

  if (!entry) {
    return (
      <div className="der-pro-page" data-test="recent-detail-page">
        <nav className="der-breadcrumb-inline" aria-label="Breadcrumb">
          <Link to="/recent">Recent work</Link>
          <span>›</span>
          <span>Details</span>
        </nav>
        <NoticeBox error title="Activity record not found" dataTest="recent-detail-error">
          {error ?? 'This activity entry could not be found or is no longer available.'}
        </NoticeBox>
        <div>
          <Link to="/recent" className="der-copy-btn">← Back to Recent work</Link>
        </div>
      </div>
    );
  }

  const title = entry.title && entry.title.trim().length > 0
    ? entry.title
    : formatEventType(entry.eventType);
  const rel = formatRelativeTime(entry.observedAt);
  const detailMap = entry.details ?? {};
  const scalarDetails = Object.entries(detailMap).filter(
    ([k, v]) => k !== 'dataValues' && v !== null && v !== undefined && typeof v !== 'object',
  );
  const nestedDataValues = detailMap.dataValues && typeof detailMap.dataValues === 'object'
    ? Object.entries(detailMap.dataValues as Record<string, unknown>)
    : [];

  return (
    <div className="der-pro-page" data-test="recent-detail-page">
      <nav className="der-breadcrumb-inline" aria-label="Breadcrumb">
        <Link to="/recent">Recent work</Link>
        <span>›</span>
        <span>{title}</span>
      </nav>

      <header className="der-pro-header">
        <div className="der-pro-header__text">
          <div className="der-pro-header__title-row">
            <h1 className="der-pro-header__title" data-test="recent-detail-heading">
              {title}
            </h1>
            <span className={outcomeClass(entry.outcome)} data-test="recent-detail-outcome">
              {entry.outcome}
            </span>
          </div>
          <p className="der-pro-header__sub">
            {entry.summary && entry.summary.trim().length > 0
              ? entry.summary
              : `Recorded on ${formatReadableDateTime(entry.observedAt)}`}
          </p>
        </div>
        <div className="der-pro-header__actions">
          <Link to="/recent" className="der-copy-btn">← Back to Recent work</Link>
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

      {error && (
        <NoticeBox warning title="Showing cached details">
          Could not refresh from server ({error}).
        </NoticeBox>
      )}

      <div className="der-grid-2">
        <section className="der-panel" data-test="recent-detail-overview">
          <div className="der-panel__head">
            <div>
              <h2 className="der-panel__title">Overview</h2>
              <p className="der-panel__subtitle">
                Canonical metadata recorded by DER Server for this activity.
              </p>
            </div>
          </div>
          <dl className="der-kv-list">
            <div className="der-kv-row">
              <dt>Record ID</dt>
              <dd data-test="recent-detail-id">
                <code className="der-code-chip">{entry.id ?? `audit:${entry.auditId}`}</code>
              </dd>
            </div>
            <div className="der-kv-row">
              <dt>Category</dt>
              <dd>{entry.category ?? 'Account'}</dd>
            </div>
            <div className="der-kv-row">
              <dt>Source</dt>
              <dd>{entry.source ?? 'AUDIT'}</dd>
            </div>
            <div className="der-kv-row">
              <dt>Event type</dt>
              <dd><code className="der-code-chip">{entry.eventType}</code></dd>
            </div>
            {entry.targetRef && (
              <div className="der-kv-row">
                <dt>Target reference</dt>
                <dd><code className="der-code-chip">{entry.targetRef}</code></dd>
              </div>
            )}
            <div className="der-kv-row">
              <dt>Outcome</dt>
              <dd><span className={outcomeClass(entry.outcome)}>{entry.outcome}</span></dd>
            </div>
            <div className="der-kv-row">
              <dt>Observed at</dt>
              <dd>
                <span>{formatReadableDateTime(entry.observedAt)}</span>
                <span className="der-kv-sub">
                  {rel ? `${rel} · ` : ''}{entry.observedAt}
                </span>
              </dd>
            </div>
          </dl>
        </section>

        <section className="der-panel" data-test="recent-detail-context">
          <div className="der-panel__head">
            <div>
              <h2 className="der-panel__title">Context &amp; attributes</h2>
              <p className="der-panel__subtitle">
                Captured fields, sync diagnostics, and request metadata attached to this entry.
              </p>
            </div>
          </div>
          {scalarDetails.length === 0 ? (
            <p style={{ margin: 0, color: 'var(--der-ink-500)' }}>
              No additional context fields were recorded for this entry.
            </p>
          ) : (
            <dl className="der-kv-list">
              {scalarDetails.map(([k, v]) => (
                <div key={k} className="der-kv-row" data-test={`recent-detail-field-${k}`}>
                  <dt>{humanizeKey(k)}</dt>
                  <dd>
                    {k.toLowerCase().includes('id') || k.toLowerCase().includes('ip') || k.toLowerCase().includes('ref')
                      ? <code className="der-code-chip">{formatScalar(v)}</code>
                      : <span>{formatScalar(v)}</span>}
                  </dd>
                </div>
              ))}
            </dl>
          )}
        </section>
      </div>

      {nestedDataValues.length > 0 && (
        <section className="der-panel" data-test="recent-detail-datavalues">
          <div className="der-panel__head">
            <div>
              <h2 className="der-panel__title">Captured data values</h2>
              <p className="der-panel__subtitle">
                Individual field values stored with this tracker or event record.
              </p>
            </div>
          </div>
          <dl className="der-kv-list">
            {nestedDataValues.map(([k, v]) => (
              <div key={k} className="der-kv-row">
                <dt><code className="der-code-chip">{k}</code></dt>
                <dd>{formatScalar(v)}</dd>
              </div>
            ))}
          </dl>
        </section>
      )}
    </div>
  );
}
