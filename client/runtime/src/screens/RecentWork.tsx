import { useCallback, useEffect, useMemo, useState } from 'react';
import {
  Button,
  Card,
  CircularLoader,
  DataTable,
  DataTableBody,
  DataTableCell,
  DataTableColumnHeader,
  DataTableHead,
  DataTableRow,
  NoticeBox,
} from '@dhis2/ui';
import * as edgeApi from '../api/edgeApi';
import type { ActivityEntry } from '../api/edgeApi';
import {
  formatEventType,
  formatReadableDateTime,
  formatRelativeTime,
} from './screenFormatters';

export interface RecentWorkProps {
  readonly api?: Pick<typeof edgeApi, 'recentActivity'>;
}

type OutcomeFilter = 'all' | 'success' | 'issues';

function isSuccessOutcome(outcome: string): boolean {
  const up = outcome.toUpperCase();
  return up === 'SUCCESS' || up === 'OK' || up === 'ALLOWED';
}

function outcomePillClass(outcome: string): string {
  const up = outcome.toUpperCase();
  if (up === 'SUCCESS' || up === 'OK' || up === 'ALLOWED') return 'der-pill der-pill--ok';
  if (up === 'DENIED' || up === 'FAILURE' || up === 'FAILED' || up === 'ERROR') {
    return 'der-pill der-pill--danger';
  }
  return 'der-pill der-pill--neutral';
}

/**
 * DC-04 Recent work — production operator activity timeline with KPI summary,
 * plain-language event descriptions, live search, outcome filters, and refresh.
 */
export function RecentWork({ api = edgeApi }: RecentWorkProps = {}): JSX.Element {
  const [entries, setEntries] = useState<ActivityEntry[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [limit, setLimit] = useState<number>(20);
  const [refreshing, setRefreshing] = useState(false);
  const [search, setSearch] = useState('');
  const [outcomeFilter, setOutcomeFilter] = useState<OutcomeFilter>('all');

  const load = useCallback(async (requestedLimit: number, isRefresh = false): Promise<void> => {
    if (isRefresh) setRefreshing(true);
    setError(null);
    try {
      const result = await api.recentActivity(requestedLimit);
      setEntries(result.entries);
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
        const result = await api.recentActivity(limit);
        if (!cancelled) {
          setEntries(result.entries);
        }
      } catch (err) {
        if (!cancelled) {
          setError(err instanceof Error ? err.message : String(err));
        }
      }
    })().catch(() => {
      /* swallowed by inner try */
    });
    return () => {
      cancelled = true;
    };
  }, [api, limit]);

  const stats = useMemo(() => {
    const list = entries ?? [];
    const succeeded = list.filter((e) => isSuccessOutcome(e.outcome)).length;
    const issues = list.length - succeeded;
    const latest = list.length > 0 ? list[0].observedAt : null;
    return { total: list.length, succeeded, issues, latest };
  }, [entries]);

  const visibleEntries = useMemo(() => {
    const list = entries ?? [];
    const q = search.trim().toLowerCase();
    return list.filter((e) => {
      if (outcomeFilter === 'success' && !isSuccessOutcome(e.outcome)) return false;
      if (outcomeFilter === 'issues' && isSuccessOutcome(e.outcome)) return false;
      if (!q) return true;
      const friendly = formatEventType(e.eventType).toLowerCase();
      return friendly.includes(q)
        || e.eventType.toLowerCase().includes(q)
        || e.outcome.toLowerCase().includes(q)
        || String(e.auditId).includes(q);
    });
  }, [entries, outcomeFilter, search]);

  if (error) {
    return (
      <div className="der-recent-work der-pro-page">
        <NoticeBox error title="Could not load recent work" dataTest="recent-error">
          {error}
        </NoticeBox>
        <div>
          <Button secondary onClick={() => { void load(limit, true); }}>
            Retry
          </Button>
        </div>
      </div>
    );
  }
  if (entries === null) {
    return <div className="der-centered"><CircularLoader small /></div>;
  }

  return (
    <div className="der-recent-work der-pro-page">
      <header className="der-pro-header">
        <div className="der-pro-header__text">
          <div className="der-pro-header__title-row">
            <h1 className="der-pro-header__title" data-test="recent-heading">Recent work</h1>
            <span className="der-pill der-pill--info">
              {stats.total} {stats.total === 1 ? 'event' : 'events'}
            </span>
          </div>
          <p className="der-pro-header__sub">
            Your personal audit trail of sign-ins, submissions, and account actions recorded
            on this DER edge appliance.
          </p>
        </div>
        <div className="der-pro-header__actions">
          <div className="der-seg-group" role="group" aria-label="Number of entries">
            {[20, 50, 100].map((n) => (
              <button
                key={n}
                type="button"
                className={`der-seg-btn ${limit === n ? 'der-seg-btn--active' : ''}`}
                onClick={() => setLimit(n)}
              >
                Last {n}
              </button>
            ))}
          </div>
          <Button
            secondary
            small
            disabled={refreshing}
            onClick={() => { void load(limit, true); }}
          >
            {refreshing ? 'Refreshing…' : 'Refresh'}
          </Button>
        </div>
      </header>

      <section className="der-kpi-grid" aria-label="Activity summary">
        <div className="der-kpi-card">
          <span className="der-kpi-card__label">Recorded actions</span>
          <div className="der-kpi-card__value">{stats.total}</div>
          <span className="der-kpi-card__hint">Showing up to {limit} most recent entries</span>
        </div>
        <div className="der-kpi-card der-kpi-card--ok">
          <span className="der-kpi-card__label">Succeeded</span>
          <div className="der-kpi-card__value">{stats.succeeded}</div>
          <span className="der-kpi-card__hint">Completed without errors or denials</span>
        </div>
        <div className={`der-kpi-card ${stats.issues > 0 ? 'der-kpi-card--danger' : 'der-kpi-card--neutral'}`}>
          <span className="der-kpi-card__label">Denied / Attention</span>
          <div className="der-kpi-card__value">{stats.issues}</div>
          <span className="der-kpi-card__hint">
            {stats.issues === 0 ? 'No failed or denied actions' : 'Review failed attempts below'}
          </span>
        </div>
        <div className="der-kpi-card der-kpi-card--accent">
          <span className="der-kpi-card__label">Latest activity</span>
          <div className="der-kpi-card__value" style={{ fontSize: 16 }}>
            {stats.latest ? (formatRelativeTime(stats.latest) || 'Recorded') : '—'}
          </div>
          <span className="der-kpi-card__hint">
            {stats.latest ? formatReadableDateTime(stats.latest) : 'No events recorded yet'}
          </span>
        </div>
      </section>

      <Card>
        <div className="der-panel">
          <div className="der-toolbar">
            <div className="der-toolbar__left">
              <input
                type="search"
                className="der-search-input"
                placeholder="Search by action, outcome, or audit ID…"
                value={search}
                aria-label="Filter recent work"
                onChange={(e) => setSearch(e.target.value)}
              />
              <div className="der-seg-group" role="group" aria-label="Filter by outcome">
                <button
                  type="button"
                  className={`der-seg-btn ${outcomeFilter === 'all' ? 'der-seg-btn--active' : ''}`}
                  onClick={() => setOutcomeFilter('all')}
                >
                  All ({stats.total})
                </button>
                <button
                  type="button"
                  className={`der-seg-btn ${outcomeFilter === 'success' ? 'der-seg-btn--active' : ''}`}
                  onClick={() => setOutcomeFilter('success')}
                >
                  Succeeded ({stats.succeeded})
                </button>
                <button
                  type="button"
                  className={`der-seg-btn ${outcomeFilter === 'issues' ? 'der-seg-btn--active' : ''}`}
                  onClick={() => setOutcomeFilter('issues')}
                >
                  Issues ({stats.issues})
                </button>
              </div>
            </div>
            {(search || outcomeFilter !== 'all') && (
              <button
                type="button"
                className="der-copy-btn"
                onClick={() => { setSearch(''); setOutcomeFilter('all'); }}
              >
                Clear filters
              </button>
            )}
          </div>

          <DataTable>
            <DataTableHead>
              <DataTableRow>
                <DataTableColumnHeader>Audit ID</DataTableColumnHeader>
                <DataTableColumnHeader>Action</DataTableColumnHeader>
                <DataTableColumnHeader>Outcome</DataTableColumnHeader>
                <DataTableColumnHeader>Observed at</DataTableColumnHeader>
              </DataTableRow>
            </DataTableHead>
            <DataTableBody>
              {entries.length === 0 ? (
                <DataTableRow>
                  <DataTableCell colSpan="4">No activity recorded yet.</DataTableCell>
                </DataTableRow>
              ) : visibleEntries.length === 0 ? (
                <DataTableRow>
                  <DataTableCell colSpan="4">
                    No activity entries match your current filter.
                  </DataTableCell>
                </DataTableRow>
              ) : (
                visibleEntries.map((e) => {
                  const rel = formatRelativeTime(e.observedAt);
                  return (
                    <DataTableRow key={e.auditId} dataTest={`recent-row-${e.auditId}`}>
                      <DataTableCell>
                        <code className="der-code-chip">#{e.auditId}</code>
                      </DataTableCell>
                      <DataTableCell>
                        <div className="der-event-label">
                          <span className="der-event-label__primary">
                            {formatEventType(e.eventType)}
                          </span>
                          <span className="der-event-label__code">{e.eventType}</span>
                        </div>
                      </DataTableCell>
                      <DataTableCell>
                        <span className={outcomePillClass(e.outcome)}>{e.outcome}</span>
                      </DataTableCell>
                      <DataTableCell>
                        <div className="der-event-label">
                          <span className="der-event-label__primary">
                            {formatReadableDateTime(e.observedAt)}
                          </span>
                          <span className="der-event-label__code">
                            {rel ? `${rel} · ` : ''}{e.observedAt}
                          </span>
                        </div>
                      </DataTableCell>
                    </DataTableRow>
                  );
                })
              )}
            </DataTableBody>
          </DataTable>
        </div>
      </Card>
    </div>
  );
}
