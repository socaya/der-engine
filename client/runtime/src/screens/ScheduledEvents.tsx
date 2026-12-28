import { useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { DataTable, DataTableBody, DataTableCell, DataTableColumnHeader, DataTableHead, DataTableRow } from '@dhis2/ui';
import * as edgeApi from '../api/edgeApi';
import { useOrgUnitBinding } from '../orgunit/OrgUnitBindingContext';
import { ScreenCard, StatusPill } from '../shell/ScreenCard';
import { EmptyBlock, ErrorBlock, LoadingBlock, OfflineBanner } from '../components/ScreenStates';

export interface ScheduledEventRow {
  readonly event: string;
  readonly program: string;
  readonly programStage: string;
  readonly orgUnit: string;
  readonly dueAt: string;
  readonly status: string;
}

export interface ScheduledEventsProps {
  readonly load?: () => Promise<readonly ScheduledEventRow[]>;
  readonly api?: Pick<typeof edgeApi, 'listScheduledEvents'>;
}

function statusTone(status: string): 'warning' | 'danger' | 'success' | 'info' | 'neutral' {
  switch (status.toUpperCase()) {
    case 'OVERDUE':
      return 'danger';
    case 'SCHEDULE':
      return 'warning';
    case 'COMPLETED':
      return 'success';
    case 'ACTIVE':
      return 'info';
    default:
      return 'neutral';
  }
}

/** DC-15 — scheduled / due-today events. */
export function ScheduledEvents({ load, api = edgeApi }: ScheduledEventsProps = {}): JSX.Element {
  const binding = useOrgUnitBinding();
  const boundOu = binding.state.status === 'READY' && binding.state.binding.bound
    ? binding.state.binding.orgUnitId ?? undefined
    : undefined;

  const [rows, setRows] = useState<readonly ScheduledEventRow[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [query, setQuery] = useState('');

  useEffect(() => {
    let cancelled = false;
    const impl = load ?? (async (): Promise<readonly ScheduledEventRow[]> => {
      const resp = await api.listScheduledEvents(boundOu);
      return (resp.events ?? []).map((ev) => ({
        event: ev.event,
        program: ev.program,
        programStage: ev.programStage,
        orgUnit: ev.orgUnit,
        dueAt: ev.scheduledAt ?? ev.occurredAt,
        status: ev.status,
      }));
    });
    impl()
      .then((r) => { if (!cancelled) setRows(r); })
      .catch((err: unknown) => {
        if (!cancelled) setError(err instanceof Error ? err.message : String(err));
      });
    return () => { cancelled = true; };
  }, [load, api, boundOu]);

  const filtered = useMemo(() => {
    if (!rows) return [];
    const needle = query.trim().toLowerCase();
    if (!needle) return rows;
    return rows.filter((r) =>
      r.event.toLowerCase().includes(needle)
      || r.program.toLowerCase().includes(needle)
      || r.programStage.toLowerCase().includes(needle)
      || r.status.toLowerCase().includes(needle));
  }, [rows, query]);

  if (error) {
    return <ErrorBlock title="Scheduled events failed" testId="scheduled-error">{error}</ErrorBlock>;
  }
  if (rows === null) {
    return <LoadingBlock testId="scheduled-loading" />;
  }
  return (
    <div className="der-scheduled">
      <ScreenCard
        title={<span data-test="scheduled-heading">Scheduled events</span>}
        actions={
          <StatusPill tone={rows.length > 0 ? 'warning' : 'neutral'}>
            {rows.length} due
          </StatusPill>
        }
      >
        <OfflineBanner testId="scheduled-offline" />
        {rows.length === 0 ? (
          <EmptyBlock title="Nothing due" testId="scheduled-empty">
            No scheduled events due at this edge today.
          </EmptyBlock>
        ) : (
          <>
            <div className="der-picker-toolbar">
              <input
                type="search"
                className="der-picker-filter"
                data-test="scheduled-filter"
                placeholder="Filter by event, program, or stage…"
                aria-label="Filter scheduled events"
                value={query}
                onChange={(e) => setQuery(e.target.value)}
              />
            </div>
            {filtered.length === 0 ? (
              <EmptyBlock title="No matching events" testId="scheduled-no-match">
                No scheduled events match &ldquo;{query.trim()}&rdquo;.
              </EmptyBlock>
            ) : (
              <DataTable>
                <DataTableHead>
                  <DataTableRow>
                    <DataTableColumnHeader>Event</DataTableColumnHeader>
                    <DataTableColumnHeader>Due</DataTableColumnHeader>
                    <DataTableColumnHeader>Program</DataTableColumnHeader>
                    <DataTableColumnHeader>Status</DataTableColumnHeader>
                  </DataTableRow>
                </DataTableHead>
                <DataTableBody>
                  {filtered.map((r) => (
                    <DataTableRow key={r.event}>
                      <DataTableCell>
                        <Link
                          to={`/tracker/${r.program}/stage/${r.programStage}/new`}
                          data-test={`scheduled-event-${r.event}`}
                        >
                          {r.event.slice(0, 8)}…
                        </Link>
                      </DataTableCell>
                      <DataTableCell>{r.dueAt}</DataTableCell>
                      <DataTableCell>{r.program}</DataTableCell>
                      <DataTableCell>
                        <StatusPill tone={statusTone(r.status)}>{r.status}</StatusPill>
                      </DataTableCell>
                    </DataTableRow>
                  ))}
                </DataTableBody>
              </DataTable>
            )}
          </>
        )}
      </ScreenCard>
    </div>
  );
}
