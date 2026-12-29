import { useCallback, useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import {
  Button,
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
} from './screenFormatters';

export interface RecentWorkProps {
  readonly api?: Pick<typeof edgeApi, 'recentActivity'>;
}

type CategoryFilter = 'all' | 'work' | 'account' | 'issues';

function entryIdFor(e: ActivityEntry): string {
  return e.id && e.id.trim().length > 0 ? e.id : `audit:${e.auditId}`;
}

function entryCategoryFor(e: ActivityEntry): string {
  if (e.category && e.category.trim().length > 0) return e.category;
  const up = e.eventType.toUpperCase();
  if (up.includes('WORKFLOW') || up.includes('APP')) return 'Apps';
  if (up.includes('AGGREGATE') || up.includes('EVENT') || up.includes('TRACKER') || up.includes('ENROLLMENT')) {
    return 'Data capture';
  }
  return 'Account';
}

function entryTitleFor(e: ActivityEntry): string {
  return e.title && e.title.trim().length > 0 ? e.title : formatEventType(e.eventType);
}

function entrySummaryFor(e: ActivityEntry): string {
  if (e.summary && e.summary.trim().length > 0) return e.summary;
  if (e.targetRef && e.targetRef.trim().length > 0) return e.targetRef;
  return e.eventType;
}

function isIssueOutcome(outcome: string): boolean {
  const up = outcome.toUpperCase();
  return up === 'DENIED' || up === 'FAILURE' || up === 'FAILED'
    || up === 'ERROR' || up === 'REJECTED' || up === 'REVIEW';
}

function isWorkEntry(e: ActivityEntry): boolean {
  const src = (e.source ?? '').toUpperCase();
  if (src === 'JOURNAL' || src === 'WORKFLOW' || src === 'TRACKER') return true;
  const cat = entryCategoryFor(e).toLowerCase();
  return cat.includes('data') || cat.includes('workflow') || cat.includes('tracker');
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

function formatCompactTime(iso: string): string {
  const parsed = Date.parse(iso);
  if (Number.isNaN(parsed)) return iso;
  try {
    return new Intl.DateTimeFormat(undefined, {
      month: 'short',
      day: '2-digit',
      hour: '2-digit',
      minute: '2-digit',
    }).format(new Date(parsed));
  } catch {
    return formatReadableDateTime(iso);
  }
}

/**
 * DC-04 Recent work — full-width single-line operational activity feed
 * covering data capture, sync submissions, workflows, tracker events,
 * app launches, and account/security actions, with a dedicated detail page.
 */
export function RecentWork({ api = edgeApi }: RecentWorkProps = {}): JSX.Element {
  const [entries, setEntries] = useState<ActivityEntry[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [limit, setLimit] = useState<number>(20);
  const [refreshing, setRefreshing] = useState(false);
  const [search, setSearch] = useState('');
  const [filter, setFilter] = useState<CategoryFilter>('all');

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

  const counts = useMemo(() => {
    const list = entries ?? [];
    const work = list.filter(isWorkEntry).length;
    const issues = list.filter((e) => isIssueOutcome(e.outcome)).length;
    return {
      all: list.length,
      work,
      account: list.length - work,
      issues,
    };
  }, [entries]);

  const visibleEntries = useMemo(() => {
    const list = entries ?? [];
    const q = search.trim().toLowerCase();
    return list.filter((e) => {
      if (filter === 'work' && !isWorkEntry(e)) return false;
      if (filter === 'account' && isWorkEntry(e)) return false;
      if (filter === 'issues' && !isIssueOutcome(e.outcome)) return false;
      if (!q) return true;
      return entryTitleFor(e).toLowerCase().includes(q)
        || entrySummaryFor(e).toLowerCase().includes(q)
        || entryCategoryFor(e).toLowerCase().includes(q)
        || e.eventType.toLowerCase().includes(q)
        || e.outcome.toLowerCase().includes(q)
        || entryIdFor(e).toLowerCase().includes(q);
    });
  }, [entries, filter, search]);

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
            <span className="der-pill der-pill--neutral">
              {counts.all} {counts.all === 1 ? 'record' : 'records'}
            </span>
          </div>
          <p className="der-pro-header__sub">
            Your recent data submissions, tracker events, workflow runs, app activity, and
            account events on this edge appliance. Select any row to inspect full details.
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

      <section className="der-panel">
        <div className="der-toolbar">
          <div className="der-toolbar__left">
            <input
              type="search"
              className="der-search-input"
              placeholder="Search actions, datasets, workflows, outcomes…"
              value={search}
              aria-label="Filter recent work"
              onChange={(e) => setSearch(e.target.value)}
            />
            <div className="der-seg-group" role="group" aria-label="Filter by category">
              <button
                type="button"
                className={`der-seg-btn ${filter === 'all' ? 'der-seg-btn--active' : ''}`}
                onClick={() => setFilter('all')}
              >
                All ({counts.all})
              </button>
              <button
                type="button"
                className={`der-seg-btn ${filter === 'work' ? 'der-seg-btn--active' : ''}`}
                onClick={() => setFilter('work')}
              >
                Data &amp; workflows ({counts.work})
              </button>
              <button
                type="button"
                className={`der-seg-btn ${filter === 'account' ? 'der-seg-btn--active' : ''}`}
                onClick={() => setFilter('account')}
              >
                Account &amp; apps ({counts.account})
              </button>
              <button
                type="button"
                className={`der-seg-btn ${filter === 'issues' ? 'der-seg-btn--active' : ''}`}
                onClick={() => setFilter('issues')}
              >
                Issues ({counts.issues})
              </button>
            </div>
          </div>
          {(search || filter !== 'all') && (
            <button
              type="button"
              className="der-copy-btn"
              onClick={() => { setSearch(''); setFilter('all'); }}
            >
              Clear filters
            </button>
          )}
        </div>

        <DataTable>
          <DataTableHead>
            <DataTableRow>
              <DataTableColumnHeader>Observed</DataTableColumnHeader>
              <DataTableColumnHeader>Category</DataTableColumnHeader>
              <DataTableColumnHeader>Action</DataTableColumnHeader>
              <DataTableColumnHeader>Summary</DataTableColumnHeader>
              <DataTableColumnHeader>Outcome</DataTableColumnHeader>
              <DataTableColumnHeader />
            </DataTableRow>
          </DataTableHead>
          <DataTableBody>
            {entries.length === 0 ? (
              <DataTableRow>
                <DataTableCell colSpan="6">No activity recorded yet.</DataTableCell>
              </DataTableRow>
            ) : visibleEntries.length === 0 ? (
              <DataTableRow>
                <DataTableCell colSpan="6">
                  No activity entries match your current filter.
                </DataTableCell>
              </DataTableRow>
            ) : (
              visibleEntries.map((e) => {
                const id = entryIdFor(e);
                const detailPath = `/recent/${encodeURIComponent(id)}`;
                const rowKey = e.auditId > 0 ? `recent-row-${e.auditId}` : `recent-row-${id}`;
                const summary = entrySummaryFor(e);
                return (
                  <DataTableRow key={id} dataTest={rowKey}>
                    <DataTableCell>
                      <span title={`${formatReadableDateTime(e.observedAt)} (${e.observedAt})`}>
                        {formatCompactTime(e.observedAt)}
                      </span>
                    </DataTableCell>
                    <DataTableCell>{entryCategoryFor(e)}</DataTableCell>
                    <DataTableCell>
                      <Link
                        to={detailPath}
                        state={{ entry: e }}
                        style={{ color: 'var(--der-ink-900)', textDecoration: 'none', fontWeight: 600 }}
                      >
                        {entryTitleFor(e)}
                      </Link>
                    </DataTableCell>
                    <DataTableCell>
                      <span className="der-cell-ellipsis" title={summary}>
                        {summary}
                      </span>
                    </DataTableCell>
                    <DataTableCell>
                      <span className={outcomeClass(e.outcome)}>{e.outcome}</span>
                    </DataTableCell>
                    <DataTableCell align="right">
                      <Link
                        to={detailPath}
                        state={{ entry: e }}
                        className="der-row-link"
                        data-test={`recent-detail-link-${id}`}
                      >
                        Details →
                      </Link>
                    </DataTableCell>
                  </DataTableRow>
                );
              })
            )}
          </DataTableBody>
        </DataTable>
      </section>
    </div>
  );
}
