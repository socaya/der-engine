import { useCallback, useEffect, useMemo, useState } from 'react';
import * as edgeApi from '../../api/edgeApi';
import { Panel, Status, SyncStatusBar, fmtAgo } from '../shared';
import { UiIcon } from '../../components/UiIcon';
import { EmptyBlock, ErrorBlock, LoadingBlock } from '../../components/ScreenStates';
import { useAlert } from '../../components/AlertStack';

const PERIOD_PRESETS = [
  { value: 'LAST_12_MONTHS', label: 'Last 12 months' },
  { value: 'LAST_3_MONTHS',  label: 'Last 3 months' },
  { value: 'THIS_YEAR',      label: 'This year' },
  { value: 'LAST_YEAR',      label: 'Last year' },
  { value: 'THIS_MONTH',     label: 'This month' },
  { value: 'LAST_MONTH',     label: 'Last month' },
];

const AGG_TYPES: Array<{ value: string; label: string }> = [
  { value: 'SUM', label: 'Sum' },
  { value: 'AVG', label: 'Average' },
  { value: 'COUNT', label: 'Count' },
  { value: 'MIN', label: 'Minimum' },
  { value: 'MAX', label: 'Maximum' },
];

const MONTHS = [
  'January', 'February', 'March', 'April', 'May', 'June',
  'July', 'August', 'September', 'October', 'November', 'December',
];

function formatPeriodLabel(iso: string): string {
  if (!iso) return '—';
  if (/^\d{6}$/.test(iso)) {
    const m = parseInt(iso.slice(4, 6), 10);
    return m >= 1 && m <= 12 ? `${MONTHS[m - 1]} ${iso.slice(0, 4)}` : iso;
  }
  if (/^\d{4}Q[1-4]$/.test(iso)) {
    return `${iso.slice(0, 4)} Q${iso.slice(5)}`;
  }
  if (/^\d{4}-\d{2}-\d{2}$/.test(iso)) {
    const [y, m, d] = iso.split('-').map(Number);
    return m >= 1 && m <= 12 ? `${d} ${MONTHS[m - 1].slice(0, 3)} ${y}` : iso;
  }
  return iso;
}

function formatRefreshCadence(cron?: string | null): string {
  if (!cron) return 'Hourly refresh';
  const trimmed = cron.trim();
  if (trimmed === '0 0 * * * ?') return 'Hourly refresh';
  if (trimmed === '0 0 */6 * * ?') return 'Every 6 hours';
  if (trimmed === '0 0 0 * * ?') return 'Daily refresh';
  if (trimmed.startsWith('0 */15 ')) return 'Every 15 minutes';
  if (trimmed.startsWith('0 */30 ')) return 'Every 30 minutes';
  return 'Scheduled refresh';
}

/**
 * `/admin/analytics` — DER Analytics Engine · Local facility analytics
 * powered by standard DHIS2 `/api/analytics` endpoints.
 */
export function DerAnalyticsOverview(): JSX.Element {
  const alert = useAlert();
  const [summary, setSummary] = useState<edgeApi.FacilitySummaryRow[] | null>(null);
  const [processed, setProcessed] = useState<edgeApi.ProcessedAnalyticsRow[]>([]);
  const [boundOrgUnit, setBoundOrgUnit] = useState<{ id: string | null; name: string | null }>({
    id: null,
    name: null,
  });
  const [lastRefreshedAt, setLastRefreshedAt] = useState<string | null>(null);
  const [quality, setQuality] = useState<edgeApi.AnalyticsQualitySummary | null>(null);
  const [metrics, setMetrics] = useState<edgeApi.AnalyticsMetricDef[]>([]);
  const [settings, setSettings] = useState<edgeApi.AnalyticsEngineSettings | null>(null);
  const [err, setErr] = useState<string | null>(null);
  const [refreshing, setRefreshing] = useState(false);

  // Table filters for processed data elements & disaggregations
  const [tableSearch, setTableSearch] = useState('');
  const [tableDomain, setTableDomain] = useState<'ALL' | 'AGGREGATE' | 'EVENT'>('ALL');

  // Standard /api/analytics query explorer state (bound to facility OrgUnit automatically)
  const [selectedDx, setSelectedDx] = useState('');
  const [period, setPeriod] = useState('LAST_12_MONTHS');
  const [aggType, setAggType] = useState<string>('SUM');
  const [querying, setQuerying] = useState(false);
  const [queryResult, setQueryResult] = useState<edgeApi.Dhis2AnalyticsResponse | null>(null);
  const [queryErr, setQueryErr] = useState<string | null>(null);

  // Build deduplicated human-readable dropdown options from processed aggregate elements + indicators
  const dxOptions = useMemo(() => {
    const seen = new Set<string>();
    const opts: Array<{ value: string; label: string; group: string }> = [];
    for (const r of processed) {
      if (r.kind !== 'AGGREGATE' || !r.dxQueryToken || seen.has(r.dxQueryToken)) continue;
      seen.add(r.dxQueryToken);
      const disagg = r.disaggregationName && r.disaggregationName.toLowerCase() !== 'default'
        ? ` (${r.disaggregationName})`
        : '';
      opts.push({
        value: r.dxQueryToken,
        label: `${r.dataElementName}${disagg}`,
        group: 'Data Elements',
      });
    }
    for (const m of metrics) {
      if (m.supportState !== 'READY' || !m.sourceUid || seen.has(m.sourceUid)) continue;
      seen.add(m.sourceUid);
      opts.push({
        value: m.sourceUid,
        label: m.displayName,
        group: 'Indicators',
      });
    }
    return opts;
  }, [processed, metrics]);

  const runStandardQuery = useCallback(async (dxToken: string, peToken: string, agg: string) => {
    if (!dxToken) return;
    setQuerying(true);
    setQueryErr(null);
    try {
      const res = await edgeApi.queryDhis2Analytics({
        dx: [dxToken],
        pe: [peToken],
        ou: ['USER_ORGUNIT'],
        ouAsFilter: true,
        aggregationType: agg,
        outputIdScheme: 'NAME',
      });
      setQueryResult(res);
    } catch (e) {
      setQueryErr(e instanceof Error ? e.message : String(e));
      setQueryResult(null);
    } finally {
      setQuerying(false);
    }
  }, []);

  const load = useCallback(async () => {
    try {
      const [sumRes, procRes, qualRes, metRes, setRes] = await Promise.allSettled([
        edgeApi.analyticsSummary(),
        edgeApi.getProcessedAnalytics(),
        edgeApi.getAnalyticsQuality(),
        edgeApi.listAnalyticsMetrics(),
        edgeApi.getAnalyticsSettings(),
      ]);
      if (sumRes.status === 'fulfilled') {
        setSummary(sumRes.value.rows ?? []);
        setLastRefreshedAt(sumRes.value.lastRefreshedAt ?? null);
      } else {
        setErr(sumRes.reason instanceof Error ? sumRes.reason.message : String(sumRes.reason));
        return;
      }
      let initialDx = selectedDx;
      if (procRes.status === 'fulfilled') {
        const procRows = procRes.value.rows ?? [];
        setProcessed(procRows);
        setBoundOrgUnit({
          id: procRes.value.orgUnitId ?? null,
          name: procRes.value.orgUnitName ?? null,
        });
        if (!initialDx && procRows.length > 0) {
          const firstAgg = procRows.find((r) => r.kind === 'AGGREGATE');
          if (firstAgg?.dxQueryToken) initialDx = firstAgg.dxQueryToken;
        }
      }
      if (qualRes.status === 'fulfilled') setQuality(qualRes.value);
      if (metRes.status === 'fulfilled') {
        const list = metRes.value.metrics ?? [];
        setMetrics(list);
        if (!initialDx && list.length > 0) {
          const firstUid = list.find((m) => m.supportState === 'READY' && m.sourceUid)?.sourceUid;
          if (firstUid) initialDx = firstUid;
        }
      }
      if (setRes.status === 'fulfilled') setSettings(setRes.value);
      if (initialDx && initialDx !== selectedDx) {
        setSelectedDx(initialDx);
        void runStandardQuery(initialDx, period, aggType);
      }
      setErr(null);
    } catch (e) {
      setErr(e instanceof Error ? e.message : String(e));
    }
  }, [selectedDx, period, aggType, runStandardQuery]);

  useEffect(() => { void load(); }, [load]);

  const onRefresh = async () => {
    setRefreshing(true);
    try {
      await Promise.allSettled([
        edgeApi.analyticsRefresh(),
        edgeApi.recomputeAnalyticsEngine(),
      ]);
      alert.show({ kind: 'success', message: 'Local facility analytics refreshed.' });
      await load();
      if (selectedDx) {
        await runStandardQuery(selectedDx, period, aggType);
      }
    } catch (e) {
      alert.show({ kind: 'critical', title: 'Refresh failed', message: (e as Error).message });
    } finally {
      setRefreshing(false);
    }
  };

  const onInspectRow = (row: edgeApi.ProcessedAnalyticsRow) => {
    const nextPe = row.kind === 'AGGREGATE' ? row.period : 'LAST_12_MONTHS';
    setSelectedDx(row.dxQueryToken);
    setPeriod(nextPe);
    void runStandardQuery(row.dxQueryToken, nextPe, aggType);
  };

  const filteredProcessed = useMemo(() => {
    const q = tableSearch.trim().toLowerCase();
    return processed.filter((r) => {
      if (tableDomain !== 'ALL' && r.kind !== tableDomain) return false;
      if (!q) return true;
      return r.dataElementName.toLowerCase().includes(q)
        || r.disaggregationName.toLowerCase().includes(q)
        || formatPeriodLabel(r.period).toLowerCase().includes(q)
        || r.period.toLowerCase().includes(q);
    });
  }, [processed, tableSearch, tableDomain]);

  const totals = useMemo(() => {
    const rows = summary ?? [];
    let agg = 0; let evt = 0; let trk = 0;
    for (const r of rows) {
      if (r.kind === 'AGGREGATE') agg += r.n;
      else if (r.kind === 'EVENT') evt += r.n;
      else trk += r.n;
    }
    const distinctElements = new Set(processed.map((r) => r.dataElementUid)).size;
    const distinctPeriods = new Set(processed.map((r) => r.period)).size;
    return { agg, evt, trk, total: agg + evt + trk, distinctElements, distinctPeriods };
  }, [summary, processed]);

  if (err && !summary) {
    return (
      <div className="ea-screen">
        <ErrorBlock title="Could not load DER Analytics" testId="der-analytics-error">
          {err}
        </ErrorBlock>
      </div>
    );
  }
  if (!summary) return <LoadingBlock testId="der-analytics-loading" />;

  const readyMetrics = metrics.filter((m) => m.supportState === 'READY').length;
  const domainBreakdown = [
    totals.agg > 0 ? `${totals.agg.toLocaleString()} Aggregate` : null,
    totals.evt > 0 ? `${totals.evt.toLocaleString()} Event` : null,
    totals.trk > 0 ? `${totals.trk.toLocaleString()} Tracker` : null,
  ].filter(Boolean).join(' · ') || 'No local records yet';

  return (
    <div className="ea-screen" data-test="der-analytics-overview">
      <SyncStatusBar
        tone="success"
        title="DER Analytics"
        statusLabel="Local only"
        subtitle={
          <>
            {boundOrgUnit.name && <span><strong>{boundOrgUnit.name}</strong></span>}
            {boundOrgUnit.name && lastRefreshedAt && <span>·</span>}
            {lastRefreshedAt && (
              <span>Updated <strong>{fmtAgo(lastRefreshedAt)}</strong></span>
            )}
            <span>·</span>
            <span>{formatRefreshCadence(settings?.refreshCron)}</span>
          </>
        }
        actions={
          <button type="button"
                  className="ea-btn ea-btn--primary ea-btn--sm"
                  data-test="analytics-refresh-now"
                  disabled={refreshing}
                  onClick={() => { void onRefresh(); }}>
            <UiIcon icon="refresh" size={14} />
            <span>{refreshing ? 'Refreshing…' : 'Refresh analytics'}</span>
          </button>
        }
      />

      {/* ── 3-cell KPI strip ── */}
      <div className="ea-overview-status" style={{ marginBottom: 16 }}>
        <div className="ea-overview-status-cell">
          <div className="ea-overview-status-label">Processed records</div>
          <div className="ea-overview-status-val">{totals.total.toLocaleString()}</div>
          <div className="ea-overview-status-sub">{domainBreakdown}</div>
        </div>
        <div className="ea-overview-status-cell">
          <div className="ea-overview-status-label">Data elements tracked</div>
          <div className="ea-overview-status-val">{totals.distinctElements.toLocaleString()}</div>
          <div className="ea-overview-status-sub">
            Across {totals.distinctPeriods.toLocaleString()} reporting {totals.distinctPeriods === 1 ? 'period' : 'periods'}
          </div>
        </div>
        <div className="ea-overview-status-cell">
          <div className="ea-overview-status-label">Materialized indicators</div>
          <div className="ea-overview-status-val">{readyMetrics}</div>
          <div className="ea-overview-status-sub">
            {quality?.contributionsTotal != null
              ? `${quality.contributionsTotal.toLocaleString()} local contributions`
              : `${metrics.length} total definitions`}
          </div>
        </div>
      </div>

      {/* ── Facility Analytics Query Explorer (Standard DHIS2 /api/analytics) ── */}
      <Panel title="Facility Analytics Explorer"
             action={boundOrgUnit.name ? <span className="ea-text-xs ea-text-muted">{boundOrgUnit.name}</span> : undefined}>
        <div className="ea-data-filterbar" style={{ marginBottom: 12 }}>
          <select
            className="ea-select"
            value={selectedDx}
            onChange={(e) => {
              const next = e.target.value;
              setSelectedDx(next);
              void runStandardQuery(next, period, aggType);
            }}
            data-test="analytics-query-dx"
            style={{ flex: 2, minWidth: 260 }}
          >
            {dxOptions.length === 0 && (
              <option value="">No local aggregate data elements yet</option>
            )}
            {dxOptions.map((opt) => (
              <option key={opt.value} value={opt.value}>{opt.label}</option>
            ))}
          </select>
          <select
            className="ea-select"
            value={period}
            onChange={(e) => {
              const next = e.target.value;
              setPeriod(next);
              if (selectedDx) void runStandardQuery(selectedDx, next, aggType);
            }}
            data-test="analytics-query-pe"
            style={{ width: 170 }}
          >
            {!PERIOD_PRESETS.some((p) => p.value === period) && (
              <option value={period}>{formatPeriodLabel(period)}</option>
            )}
            {PERIOD_PRESETS.map((p) => (
              <option key={p.value} value={p.value}>{p.label}</option>
            ))}
          </select>
          <select
            className="ea-select"
            value={aggType}
            onChange={(e) => {
              const next = e.target.value;
              setAggType(next);
              if (selectedDx) void runStandardQuery(selectedDx, period, next);
            }}
            data-test="analytics-query-agg"
            style={{ width: 120 }}
          >
            {AGG_TYPES.map((a) => <option key={a.value} value={a.value}>{a.label}</option>)}
          </select>
          <button
            type="button"
            className="ea-btn ea-btn--primary ea-btn--sm"
            data-test="analytics-query-run"
            disabled={querying || !selectedDx}
            onClick={() => { void runStandardQuery(selectedDx, period, aggType); }}
          >
            {querying ? 'Running…' : 'Analyze'}
          </button>
        </div>

        {queryErr && (
          <div className="ea-text-xs" style={{ color: 'var(--der-danger-ink)', marginBottom: 8 }}>
            {queryErr}
          </div>
        )}

        {queryResult && (
          <div className="ea-table-wrap">
            {queryResult.rows.length === 0 ? (
              <p className="ea-text-xs ea-text-muted" style={{ margin: '8px 0' }}>
                No local records found for the selected data element and period.
              </p>
            ) : (
              <table className="ea-table ea-table--dense" data-test="analytics-query-results">
                <thead>
                  <tr>
                    {queryResult.headers.map((h) => (
                      <th scope="col" key={h.name} className={h.name === 'value' ? 'ea-text-right' : ''}>
                        {h.column || h.name}
                      </th>
                    ))}
                  </tr>
                </thead>
                <tbody>
                  {queryResult.rows.map((row, idx) => (
                    <tr key={idx}>
                      {row.map((cell, ci) => {
                        const isVal = ci === row.length - 1;
                        const num = isVal ? Number(cell) : NaN;
                        return (
                          <td key={ci} className={isVal ? 'ea-mono ea-fw-medium ea-text-right' : ''}>
                            {isVal && !Number.isNaN(num) ? num.toLocaleString() : String(cell ?? '')}
                          </td>
                        );
                      })}
                    </tr>
                  ))}
                </tbody>
              </table>
            )}
          </div>
        )}
      </Panel>

      {/* ── Processed Local Data Elements & Disaggregation Dimensions ── */}
      <Panel title="Processed data elements &amp; disaggregations"
             action={<span className="ea-text-xs ea-text-muted">{filteredProcessed.length} rows</span>}>
        <div className="ea-data-filterbar" style={{ marginBottom: 10 }}>
          <input
            className="ea-input"
            value={tableSearch}
            onChange={(e) => setTableSearch(e.target.value)}
            placeholder="Search by data element, disaggregation, or period…"
            data-test="analytics-processed-search"
            style={{ flex: 1, minWidth: 220 }}
          />
          <select
            className="ea-select"
            value={tableDomain}
            onChange={(e) => setTableDomain(e.target.value as 'ALL' | 'AGGREGATE' | 'EVENT')}
            data-test="analytics-processed-domain"
            style={{ width: 150 }}
          >
            <option value="ALL">All domains</option>
            <option value="AGGREGATE">Aggregate</option>
            <option value="EVENT">Event / Tracker</option>
          </select>
        </div>

        {filteredProcessed.length === 0 ? (
          <EmptyBlock title="No processed data elements match" testId="analytics-summary-empty">
            {processed.length === 0
              ? 'Capture local Aggregate, Event, or Tracker data and click Refresh analytics.'
              : 'Adjust the search or domain filter above.'}
          </EmptyBlock>
        ) : (
          <div className="ea-table-wrap">
            <table className="ea-table ea-table--dense" data-test="analytics-summary-table">
              <thead>
                <tr>
                  <th scope="col">Data element</th>
                  <th scope="col">Disaggregation / Dimension</th>
                  <th scope="col">Period</th>
                  <th scope="col">Domain</th>
                  <th scope="col" className="ea-text-right">Value</th>
                  <th scope="col">Updated</th>
                  <th scope="col" />
                </tr>
              </thead>
              <tbody>
                {filteredProcessed.map((r, i) => (
                  <tr key={`${r.dataElementUid}-${r.disaggregationUid ?? ''}-${r.period}-${r.kind}-${i}`}>
                    <td className="ea-fw-medium">{r.dataElementName}</td>
                    <td className="ea-text-xs ea-text-muted">
                      {r.disaggregationName.toLowerCase() === 'default' ? 'Total (Default)' : r.disaggregationName}
                    </td>
                    <td className="ea-text-xs">{formatPeriodLabel(r.period)}</td>
                    <td><Status tone="info">{r.kind === 'AGGREGATE' ? 'Aggregate' : 'Event'}</Status></td>
                    <td className="ea-mono ea-text-right">
                      {r.numericSum != null
                        ? <span className="ea-fw-medium">{Number(r.numericSum).toLocaleString()}</span>
                        : <span>{r.records.toLocaleString()} {r.records === 1 ? 'record' : 'records'}</span>}
                    </td>
                    <td className="ea-text-xs ea-text-muted">
                      {r.lastUpdatedAt ? fmtAgo(r.lastUpdatedAt) : '—'}
                    </td>
                    <td className="ea-text-right">
                      {r.kind === 'AGGREGATE' && (
                        <button
                          type="button"
                          className="ea-btn ea-btn--secondary ea-btn--sm"
                          onClick={() => onInspectRow(r)}
                        >
                          Analyze
                        </button>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Panel>
    </div>
  );
}

function formatDimensionKey(raw: string): string {
  if (!raw || !raw.trim()) return 'All (Facility total)';
  return raw
    .split('|')
    .map((part) => {
      const idx = part.indexOf('=');
      if (idx <= 0) return part;
      const k = part.slice(0, idx).replace(/_/g, ' ');
      const v = part.slice(idx + 1);
      return `${k.charAt(0).toUpperCase()}${k.slice(1)}: ${v}`;
    })
    .join(' · ');
}

function formatAnalyticsType(raw?: string | null): string {
  if (!raw) return '—';
  switch (raw.toUpperCase()) {
    case 'AGGREGATE': return 'Aggregate';
    case 'EVENT': return 'Event';
    case 'ENROLLMENT': return 'Enrollment';
    case 'DERIVED': return 'Derived indicator';
    default: return raw;
  }
}

function formatAggregationLabel(raw?: string | null): string {
  if (!raw) return '—';
  switch (raw.toUpperCase()) {
    case 'SUM': return 'Sum';
    case 'AVERAGE':
    case 'AVG': return 'Average';
    case 'COUNT': return 'Count';
    case 'COUNT_DISTINCT': return 'Distinct count';
    case 'MIN': return 'Minimum';
    case 'MAX': return 'Maximum';
    default: return raw;
  }
}

function qualityTone(state: string): 'success' | 'info' | 'warning' | 'danger' {
  switch (state.toUpperCase()) {
    case 'VERIFIED':
    case 'APPROVED':
    case 'RECONCILED':
      return 'success';
    case 'PROVISIONAL':
    case 'PROPOSED':
    case 'PUBLISHED':
      return 'info';
    case 'SUPPRESSED':
    case 'DIVERGED':
      return 'warning';
    default:
      return 'danger';
  }
}

/**
 * `/admin/analytics/metrics` — Local facility metrics, materialized indicator
 * values by period, and definition coverage.
 */
export function DerAnalyticsMetrics(): JSX.Element {
  const alert = useAlert();
  const [data, setData] = useState<edgeApi.AnalyticsMetricsSummaryResponse | null>(null);
  const [quality, setQuality] = useState<edgeApi.AnalyticsQualitySummary | null>(null);
  const [search, setSearch] = useState('');
  const [stateFilter, setStateFilter] = useState('ALL');
  const [cellMetricFilter, setCellMetricFilter] = useState('ALL');
  const [recomputing, setRecomputing] = useState(false);
  const [err, setErr] = useState<string | null>(null);

  const load = useCallback(async () => {
    try {
      const [sumRes, qualRes] = await Promise.allSettled([
        edgeApi.getAnalyticsMetricsSummary(),
        edgeApi.getAnalyticsQuality(),
      ]);
      if (sumRes.status === 'fulfilled') {
        setData(sumRes.value);
      } else {
        setErr(sumRes.reason instanceof Error ? sumRes.reason.message : String(sumRes.reason));
        return;
      }
      if (qualRes.status === 'fulfilled') setQuality(qualRes.value);
      setErr(null);
    } catch (e) {
      setErr(e instanceof Error ? e.message : String(e));
    }
  }, []);

  useEffect(() => { void load(); }, [load]);

  const onRecompute = async () => {
    setRecomputing(true);
    try {
      await edgeApi.recomputeAnalyticsEngine();
      alert.show({ kind: 'success', message: 'Local metrics and indicators recomputed.' });
      await load();
    } catch (e) {
      alert.show({ kind: 'critical', title: 'Recompute failed', message: (e as Error).message });
    } finally {
      setRecomputing(false);
    }
  };

  const definitions = data?.definitions ?? [];
  const cells = data?.cells ?? [];

  const filteredDefs = useMemo(() => {
    const q = search.trim().toLowerCase();
    return definitions.filter((m) => {
      if (stateFilter !== 'ALL' && m.supportState !== stateFilter) return false;
      if (!q) return true;
      return m.displayName.toLowerCase().includes(q)
        || (m.programName ?? '').toLowerCase().includes(q)
        || (m.analyticsType ?? '').toLowerCase().includes(q);
    });
  }, [definitions, search, stateFilter]);

  const cellMetricOptions = useMemo(() => {
    const map = new Map<string, string>();
    for (const c of cells) {
      if (!map.has(c.metricId)) map.set(c.metricId, c.metricName);
    }
    return Array.from(map.entries());
  }, [cells]);

  const filteredCells = useMemo(() => {
    if (cellMetricFilter === 'ALL') return cells;
    return cells.filter((c) => c.metricId === cellMetricFilter);
  }, [cells, cellMetricFilter]);

  if (err && !data) {
    return (
      <div className="ea-screen">
        <ErrorBlock title="Failed to load metrics" testId="der-analytics-metrics-error">{err}</ErrorBlock>
      </div>
    );
  }
  if (!data) return <LoadingBlock testId="der-analytics-metrics-loading" />;

  const readyCount = definitions.filter((d) => d.supportState === 'READY').length;
  const unsupportedCount = definitions.length - readyCount;

  return (
    <div className="ea-screen" data-test="der-analytics-metrics">
      <SyncStatusBar
        tone={readyCount > 0 ? 'success' : 'info'}
        title="Metrics & Indicators"
        statusLabel={`${readyCount} active`}
        subtitle={
          <>
            <span>Local facility indicators and materialized metric values.</span>
            {quality?.freshnessAt && (
              <>
                <span>·</span>
                <span>Computed <strong>{fmtAgo(quality.freshnessAt)}</strong></span>
              </>
            )}
          </>
        }
        actions={
          <button
            type="button"
            className="ea-btn ea-btn--primary ea-btn--sm"
            data-test="analytics-metrics-recompute"
            disabled={recomputing}
            onClick={() => { void onRecompute(); }}
          >
            <UiIcon icon="refresh" size={14} />
            <span>{recomputing ? 'Recomputing…' : 'Recompute metrics'}</span>
          </button>
        }
      />

      {/* ── 3-cell KPI strip ── */}
      <div className="ea-overview-status" style={{ marginBottom: 16 }}>
        <div className="ea-overview-status-cell">
          <div className="ea-overview-status-label">Active definitions</div>
          <div className="ea-overview-status-val">{readyCount}</div>
          <div className="ea-overview-status-sub">
            {unsupportedCount > 0
              ? `${definitions.length} total (${unsupportedCount} unsupported)`
              : `${definitions.length} total definitions`}
          </div>
        </div>
        <div className="ea-overview-status-cell">
          <div className="ea-overview-status-label">Materialized cells</div>
          <div className="ea-overview-status-val">{data.totalCells.toLocaleString()}</div>
          <div className="ea-overview-status-sub">
            {cellMetricOptions.length} {cellMetricOptions.length === 1 ? 'indicator' : 'indicators'} with values
          </div>
        </div>
        <div className="ea-overview-status-cell">
          <div className="ea-overview-status-label">Local contributions</div>
          <div className="ea-overview-status-val">
            {(quality?.contributionsTotal ?? 0).toLocaleString()}
          </div>
          <div className="ea-overview-status-sub">
            {quality?.freshnessAt ? `Updated ${fmtAgo(quality.freshnessAt)}` : 'Awaiting first computation'}
          </div>
        </div>
      </div>

      {/* ── Computed Indicator Values ── */}
      <Panel title="Computed indicator values"
             action={<span className="ea-text-xs ea-text-muted">{filteredCells.length} rows</span>}>
        {cellMetricOptions.length > 1 && (
          <div className="ea-data-filterbar" style={{ marginBottom: 10 }}>
            <select
              className="ea-select"
              value={cellMetricFilter}
              onChange={(e) => setCellMetricFilter(e.target.value)}
              data-test="analytics-cells-metric-filter"
              style={{ minWidth: 260 }}
            >
              <option value="ALL">All indicators ({cells.length} cells)</option>
              {cellMetricOptions.map(([id, name]) => (
                <option key={id} value={id}>{name}</option>
              ))}
            </select>
          </div>
        )}

        {filteredCells.length === 0 ? (
          <EmptyBlock title="No computed indicator values yet" testId="analytics-cells-empty">
            Click <strong>Recompute metrics</strong> above after capturing local facility data to populate indicator values.
          </EmptyBlock>
        ) : (
          <div className="ea-table-wrap">
            <table className="ea-table ea-table--dense" data-test="analytics-cells-table">
              <thead>
                <tr>
                  <th scope="col">Indicator / Metric</th>
                  <th scope="col">Period</th>
                  <th scope="col">Disaggregation</th>
                  <th scope="col" className="ea-text-right">Value</th>
                  <th scope="col" className="ea-text-right">Contributions</th>
                  <th scope="col">Quality</th>
                  <th scope="col">Computed</th>
                </tr>
              </thead>
              <tbody>
                {filteredCells.map((c, idx) => {
                  const numVal = c.value != null ? Number(c.value) : NaN;
                  return (
                    <tr key={`${c.metricId}-${c.periodKey}-${c.dimensionKey}-${idx}`}>
                      <td className="ea-fw-medium">{c.metricName}</td>
                      <td className="ea-text-xs">{formatPeriodLabel(c.periodKey)}</td>
                      <td className="ea-text-xs ea-text-muted">{formatDimensionKey(c.dimensionKey)}</td>
                      <td className="ea-mono ea-fw-medium ea-text-right">
                        {!Number.isNaN(numVal) ? numVal.toLocaleString() : '—'}
                      </td>
                      <td className="ea-mono ea-text-xs ea-text-right">
                        {c.countValue != null ? c.countValue.toLocaleString() : '—'}
                      </td>
                      <td>
                        <Status tone={qualityTone(c.qualityState)}>
                          {c.qualityState.charAt(0) + c.qualityState.slice(1).toLowerCase()}
                        </Status>
                      </td>
                      <td className="ea-text-xs ea-text-muted">
                        {c.freshnessAt ? fmtAgo(c.freshnessAt) : '—'}
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        )}
      </Panel>

      {/* ── Metric & Indicator Definitions ── */}
      <Panel title="Indicator definitions"
             action={<span className="ea-text-xs ea-text-muted">{filteredDefs.length} of {definitions.length}</span>}>
        <div className="ea-data-filterbar" style={{ marginBottom: 12 }}>
          <input
            className="ea-input"
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            placeholder="Search by indicator name, program, or domain…"
            style={{ flex: 1, minWidth: 220 }}
          />
          <select className="ea-select" value={stateFilter} onChange={(e) => setStateFilter(e.target.value)}
                  style={{ width: 160 }}>
            <option value="ALL">All states</option>
            <option value="READY">Active</option>
            <option value="UNSUPPORTED">Unsupported</option>
          </select>
        </div>

        {filteredDefs.length === 0 ? (
          <EmptyBlock title="No matching definitions" testId="analytics-metrics-empty">
            Sync metadata from Central DHIS2 to import Program Indicators and local metric definitions.
          </EmptyBlock>
        ) : (
          <div className="ea-table-wrap">
            <table className="ea-table ea-table--dense" data-test="analytics-metrics-table">
              <thead>
                <tr>
                  <th scope="col">Indicator / Metric</th>
                  <th scope="col">Program / Domain</th>
                  <th scope="col">Aggregation</th>
                  <th scope="col" className="ea-text-right">Periods</th>
                  <th scope="col" className="ea-text-right">Latest value</th>
                  <th scope="col">Status</th>
                </tr>
              </thead>
              <tbody>
                {filteredDefs.map((m) => {
                  const latestNum = m.latestValue != null ? Number(m.latestValue) : NaN;
                  return (
                    <tr key={m.id}>
                      <td>
                        <div className="ea-fw-medium">{m.displayName}</div>
                        {m.unsupportedReason && (
                          <div className="ea-text-xs ea-text-muted">{m.unsupportedReason}</div>
                        )}
                      </td>
                      <td>
                        <div className="ea-text-xs">{m.programName ?? formatAnalyticsType(m.analyticsType)}</div>
                        <div className="ea-text-xs ea-text-muted">{formatAnalyticsType(m.analyticsType)}</div>
                      </td>
                      <td className="ea-text-xs">{formatAggregationLabel(m.aggregationType)}</td>
                      <td className="ea-mono ea-text-xs ea-text-right">
                        {m.periodCount > 0 ? m.periodCount.toLocaleString() : '—'}
                      </td>
                      <td className="ea-mono ea-text-right">
                        {!Number.isNaN(latestNum) ? (
                          <>
                            <span className="ea-fw-medium">{latestNum.toLocaleString()}</span>
                            {m.latestPeriod && (
                              <div className="ea-text-xs ea-text-muted">{formatPeriodLabel(m.latestPeriod)}</div>
                            )}
                          </>
                        ) : <span className="ea-text-muted">—</span>}
                      </td>
                      <td>
                        <Status tone={m.supportState === 'READY' ? 'success' : 'warning'}>
                          {m.supportState === 'READY' ? 'Active' : 'Unsupported'}
                        </Status>
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        )}
      </Panel>
    </div>
  );
}

const DEFAULT_SETTINGS: Partial<edgeApi.AnalyticsEngineSettings> = {
  enabled: true,
  refreshCron: '0 0 * * * ?',
  columnarFlushMinutes: 15,
  minCellSize: 0,
};

/**
 * `/admin/analytics/settings` — Manage local DER Analytics Engine settings,
 * view live storage & job health, and trigger on-demand maintenance.
 */
export function DerAnalyticsSettings(): JSX.Element {
  const alert = useAlert();
  const [settings, setSettings] = useState<edgeApi.AnalyticsEngineSettings | null>(null);
  const [jobs, setJobs] = useState<edgeApi.AnalyticsJobsStatus | null>(null);
  const [quality, setQuality] = useState<edgeApi.AnalyticsQualitySummary | null>(null);
  const [saving, setSaving] = useState(false);
  const [busyAction, setBusyAction] = useState<string | null>(null);
  const [err, setErr] = useState<string | null>(null);

  const load = useCallback(async () => {
    try {
      const [setRes, jobRes, qualRes] = await Promise.allSettled([
        edgeApi.getAnalyticsSettings(),
        edgeApi.getAnalyticsEngineJobs(),
        edgeApi.getAnalyticsQuality(),
      ]);
      if (setRes.status === 'fulfilled') {
        setSettings(setRes.value);
      } else {
        setErr(setRes.reason instanceof Error ? setRes.reason.message : String(setRes.reason));
        return;
      }
      if (jobRes.status === 'fulfilled') setJobs(jobRes.value);
      if (qualRes.status === 'fulfilled') setQuality(qualRes.value);
      setErr(null);
    } catch (e) {
      setErr(e instanceof Error ? e.message : String(e));
    }
  }, []);

  useEffect(() => { void load(); }, [load]);

  const onSave = async () => {
    if (!settings) return;
    setSaving(true);
    try {
      const saved = await edgeApi.updateAnalyticsSettings(settings);
      setSettings(saved);
      alert.show({ kind: 'success', message: 'Analytics settings saved.' });
    } catch (e) {
      alert.show({ kind: 'critical', title: 'Save failed', message: (e as Error).message });
    } finally {
      setSaving(false);
    }
  };

  const onResetDefaults = () => {
    if (!settings) return;
    setSettings({ ...settings, ...DEFAULT_SETTINGS });
    alert.show({ kind: 'info', message: 'Recommended defaults loaded — click Save settings to apply.' });
  };

  const runMaintenance = async (
    key: string,
    label: string,
    fn: () => Promise<unknown>,
  ) => {
    setBusyAction(key);
    try {
      await fn();
      alert.show({ kind: 'success', message: `${label} completed.` });
      await load();
    } catch (e) {
      alert.show({ kind: 'critical', title: `${label} failed`, message: (e as Error).message });
    } finally {
      setBusyAction(null);
    }
  };

  if (err && !settings) {
    return (
      <div className="ea-screen">
        <ErrorBlock title="Failed to load settings" testId="der-analytics-settings-error">{err}</ErrorBlock>
      </div>
    );
  }
  if (!settings) return <LoadingBlock testId="der-analytics-settings-loading" />;

  const columnarState = jobs?.columnar?.state ?? 'IDLE';
  const deadLetters = jobs?.deadLetters ?? 0;

  return (
    <div className="ea-screen" data-test="der-analytics-settings">
      <SyncStatusBar
        tone={settings.enabled ? 'success' : 'warning'}
        title="Analytics Settings"
        statusLabel={settings.enabled ? 'Active · Local only' : 'Manual only'}
        subtitle={
          <>
            <span>Local-only processing schedules, privacy suppression, and storage maintenance.</span>
            {settings.updatedAt && (
              <>
                <span>·</span>
                <span>Saved <strong>{fmtAgo(settings.updatedAt)}</strong></span>
              </>
            )}
          </>
        }
        actions={
          <div style={{ display: 'flex', gap: 8 }}>
            <button
              type="button"
              className="ea-btn ea-btn--secondary ea-btn--sm"
              onClick={onResetDefaults}
              disabled={saving}
            >
              Reset defaults
            </button>
            <button
              type="button"
              className="ea-btn ea-btn--primary ea-btn--sm"
              data-test="analytics-settings-save"
              disabled={saving}
              onClick={() => { void onSave(); }}
            >
              {saving ? 'Saving…' : 'Save settings'}
            </button>
          </div>
        }
      />

      {/* ── 3-cell Operational Health Strip ── */}
      <div className="ea-overview-status" style={{ marginBottom: 16 }}>
        <div className="ea-overview-status-cell">
          <div className="ea-overview-status-label">Processing scope</div>
          <div className="ea-overview-status-val">Local DER only</div>
          <div className="ea-overview-status-sub">
            {formatRefreshCadence(settings.refreshCron)} · Zero Central load
          </div>
        </div>
        <div className="ea-overview-status-cell">
          <div className="ea-overview-status-label">Storage engine</div>
          <div className="ea-overview-status-val">
            {columnarState.charAt(0) + columnarState.slice(1).toLowerCase()}
          </div>
          <div className="ea-overview-status-sub">
            {deadLetters === 0 ? '0 failed updates' : `${deadLetters} dead-letter updates`}
          </div>
        </div>
        <div className="ea-overview-status-cell">
          <div className="ea-overview-status-label">Data freshness</div>
          <div className="ea-overview-status-val">
            {quality?.freshnessAt ? fmtAgo(quality.freshnessAt) : 'Not yet run'}
          </div>
          <div className="ea-overview-status-sub">
            {(quality?.contributionsTotal ?? 0).toLocaleString()} local contributions indexed
          </div>
        </div>
      </div>

      {/* ── Local Processing & Privacy Configuration ── */}
      <Panel title="Local processing &amp; privacy configuration">
        <div className="ea-table-wrap">
          <table className="ea-table ea-table--dense">
            <thead>
              <tr>
                <th scope="col" style={{ width: '26%' }}>Setting</th>
                <th scope="col">Description</th>
                <th scope="col" style={{ width: '260px' }}>Configured value</th>
              </tr>
            </thead>
            <tbody>
              <tr>
                <td className="ea-fw-medium">Analytics scope</td>
                <td className="ea-text-xs ea-text-muted">
                  Analytics runs exclusively on local DER Server captures and never queries Central DHIS2.
                </td>
                <td>
                  <Status tone="success">Local only (locked)</Status>
                </td>
              </tr>
              <tr>
                <td className="ea-fw-medium">Automatic processing</td>
                <td className="ea-text-xs ea-text-muted">
                  Materialize local facility summaries and indicator cells automatically in the background.
                </td>
                <td>
                  <select
                    className="ea-select"
                    value={settings.enabled ? 'true' : 'false'}
                    onChange={(e) => setSettings({ ...settings, enabled: e.target.value === 'true' })}
                    style={{ width: '100%' }}
                  >
                    <option value="true">Enabled (recommended)</option>
                    <option value="false">Disabled (manual refresh only)</option>
                  </select>
                </td>
              </tr>
              <tr>
                <td className="ea-fw-medium">Summary refresh cadence</td>
                <td className="ea-text-xs ea-text-muted">
                  How frequently local facility summaries refresh. Slower intervals keep edge CPU &amp; disk idle.
                </td>
                <td>
                  <select
                    className="ea-select"
                    value={settings.refreshCron}
                    onChange={(e) => setSettings({ ...settings, refreshCron: e.target.value })}
                    data-test="analytics-settings-cron"
                    style={{ width: '100%' }}
                  >
                    <option value="0 0 * * * ?">Hourly (recommended)</option>
                    <option value="0 */30 * * * ?">Every 30 minutes</option>
                    <option value="0 0 */6 * * ?">Every 6 hours</option>
                    <option value="0 0 3 * * ?">Daily at 03:00</option>
                  </select>
                </td>
              </tr>
              <tr>
                <td className="ea-fw-medium">Columnar snapshot flush</td>
                <td className="ea-text-xs ea-text-muted">
                  Cadence for compacting local columnar segments (reduces unnecessary disk writes on idle appliances).
                </td>
                <td>
                  <select
                    className="ea-select"
                    value={String(settings.columnarFlushMinutes)}
                    onChange={(e) => setSettings({ ...settings, columnarFlushMinutes: Number(e.target.value) })}
                    data-test="analytics-settings-flush"
                    style={{ width: '100%' }}
                  >
                    <option value="15">Every 15 minutes (recommended)</option>
                    <option value="30">Every 30 minutes</option>
                    <option value="60">Hourly</option>
                    <option value="0">Disabled</option>
                  </select>
                </td>
              </tr>
              <tr>
                <td className="ea-fw-medium">Small-cell privacy threshold</td>
                <td className="ea-text-xs ea-text-muted">
                  Suppress indicator cells backed by fewer than N contributions to protect patient confidentiality (0 = off).
                </td>
                <td>
                  <select
                    className="ea-select"
                    value={String(settings.minCellSize)}
                    onChange={(e) => setSettings({ ...settings, minCellSize: Number(e.target.value) })}
                    data-test="analytics-settings-mincell"
                    style={{ width: '100%' }}
                  >
                    <option value="0">Off (show all counts)</option>
                    <option value="3">Suppress counts &lt; 3</option>
                    <option value="5">Suppress counts &lt; 5 (recommended for clinical)</option>
                    <option value="10">Suppress counts &lt; 10</option>
                  </select>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </Panel>

      {/* ── Maintenance & On-Demand Operations ── */}
      <Panel title="Maintenance &amp; on-demand operations"
             action={<span className="ea-text-xs ea-text-muted">Runs locally on DER Server</span>}>
        <div className="ea-table-wrap">
          <table className="ea-table ea-table--dense" data-test="analytics-maintenance-actions">
            <thead>
              <tr>
                <th scope="col" style={{ width: '26%' }}>Operation</th>
                <th scope="col">Effect</th>
                <th scope="col" style={{ width: '180px' }} />
              </tr>
            </thead>
            <tbody>
              <tr>
                <td className="ea-fw-medium">Refresh facility summaries</td>
                <td className="ea-text-xs ea-text-muted">
                  Rebuilds the local aggregate and event facility summary views from current captures.
                </td>
                <td className="ea-text-right">
                  <button
                    type="button"
                    className="ea-btn ea-btn--secondary ea-btn--sm"
                    disabled={busyAction !== null}
                    onClick={() => {
                      void runMaintenance('refresh', 'Facility summary refresh', () => edgeApi.analyticsRefresh());
                    }}
                  >
                    {busyAction === 'refresh' ? 'Refreshing…' : 'Run refresh'}
                  </button>
                </td>
              </tr>
              <tr>
                <td className="ea-fw-medium">Recompute local indicators</td>
                <td className="ea-text-xs ea-text-muted">
                  Re-evaluates all active metric and Program Indicator cells from local facility records.
                </td>
                <td className="ea-text-right">
                  <button
                    type="button"
                    className="ea-btn ea-btn--secondary ea-btn--sm"
                    disabled={busyAction !== null}
                    onClick={() => {
                      void runMaintenance('recompute', 'Indicator recomputation', () => edgeApi.recomputeAnalyticsEngine());
                    }}
                  >
                    {busyAction === 'recompute' ? 'Computing…' : 'Recompute now'}
                  </button>
                </td>
              </tr>
              <tr>
                <td className="ea-fw-medium">Flush columnar snapshots</td>
                <td className="ea-text-xs ea-text-muted">
                  Compacts and flushes pending local analytics segments to disk immediately.
                </td>
                <td className="ea-text-right">
                  <button
                    type="button"
                    className="ea-btn ea-btn--secondary ea-btn--sm"
                    disabled={busyAction !== null}
                    onClick={() => {
                      void runMaintenance('flush', 'Columnar flush', () => edgeApi.runColumnarFlush());
                    }}
                  >
                    {busyAction === 'flush' ? 'Flushing…' : 'Flush segments'}
                  </button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </Panel>

      {/* ── Standard DHIS2 Compatibility Surface ── */}
      <Panel title="Standard DHIS2 analytics compatibility"
             action={<span className="ea-text-xs ea-text-muted">Used by DHIS2 Data Visualizer, Dashboards &amp; Event Reports</span>}>
        <div className="ea-table-wrap">
          <table className="ea-table ea-table--dense" data-test="analytics-standard-endpoints">
            <thead>
              <tr>
                <th scope="col">Standard endpoint</th>
                <th scope="col">Supported domain</th>
                <th scope="col">Data source</th>
              </tr>
            </thead>
            <tbody>
              {(settings.standardEndpoints ?? []).map((ep) => (
                <tr key={ep.endpoint}>
                  <td className="ea-mono ea-text-xs">{ep.endpoint}</td>
                  <td className="ea-text-xs">{ep.domain}</td>
                  <td><Status tone="success">{ep.scope}</Status></td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </Panel>
    </div>
  );
}
