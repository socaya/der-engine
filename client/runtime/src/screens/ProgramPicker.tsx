import { useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { DataTable, DataTableBody, DataTableCell, DataTableColumnHeader, DataTableHead, DataTableRow } from '@dhis2/ui';
import * as edgeApi from '../api/edgeApi';
import type { MetadataListItem } from '../api/edgeApi';
import { ScreenCard, StatusPill } from '../shell/ScreenCard';
import { EmptyBlock, ErrorBlock, LoadingBlock, OfflineBanner } from '../components/ScreenStates';
import { DomainHandoverBar } from '../handovers/DomainHandoverBar';

export interface ProgramPickerProps {
  readonly api?: Pick<typeof edgeApi, 'metadataList' | 'health'>;
}

/** DC-08 — Program picker. Routes to event-only or tracker flow based on programType. */
export function ProgramPicker({ api = edgeApi }: ProgramPickerProps = {}): JSX.Element {
  const [items, setItems] = useState<MetadataListItem[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [offline, setOffline] = useState(false);
  const [query, setQuery] = useState('');

  useEffect(() => {
    let cancelled = false;
    (async () => {
      try {
        const h = await api.health();
        if (!cancelled) {
          setOffline(!h.dhis2Integrated);
        }
        const resp = await api.metadataList('programs');
        if (!cancelled) {
          setItems((resp.programs ?? resp.items ?? []) as MetadataListItem[]);
        }
      } catch (err) {
        if (!cancelled) {
          setError(err instanceof Error ? err.message : String(err));
        }
      }
    })().catch(() => undefined);
    return () => { cancelled = true; };
  }, [api]);

  const filtered = useMemo(() => {
    if (!items) return [];
    const needle = query.trim().toLowerCase();
    if (!needle) return items;
    return items.filter((p) =>
      p.displayName.toLowerCase().includes(needle)
      || p.id.toLowerCase().includes(needle)
      || String(p.programType ?? '').toLowerCase().includes(needle));
  }, [items, query]);

  if (error) {
    return <ErrorBlock title="Could not load programs" testId="programs-error">{error}</ErrorBlock>;
  }
  if (items === null) {
    return <LoadingBlock testId="programs-loading" />;
  }
  return (
    <div className="der-programs">
      <ScreenCard
        title={<span data-test="programs-heading">Programs</span>}
        actions={
          <StatusPill tone={offline ? 'warning' : 'info'}>
            {items.length} program{items.length === 1 ? '' : 's'}
          </StatusPill>
        }
      >
        {offline && <OfflineBanner testId="programs-offline" />}
        <DomainHandoverBar domains={['EVENT', 'TRACKER']} />
        {items.length === 0 ? (
          <EmptyBlock title="No programs available" testId="programs-empty">
            Run a metadata sync (admin) to populate the mirror.
          </EmptyBlock>
        ) : (
          <>
            <div className="der-picker-toolbar">
              <input
                type="search"
                className="der-picker-filter"
                data-test="programs-filter"
                placeholder="Filter programs…"
                aria-label="Filter programs"
                value={query}
                onChange={(e) => setQuery(e.target.value)}
              />
            </div>
            {filtered.length === 0 ? (
              <EmptyBlock title="No matching programs" testId="programs-no-match">
                No programs match &ldquo;{query.trim()}&rdquo;.
              </EmptyBlock>
            ) : (
              <DataTable>
                <DataTableHead>
                  <DataTableRow>
                    <DataTableColumnHeader>Program</DataTableColumnHeader>
                    <DataTableColumnHeader>Type</DataTableColumnHeader>
                    <DataTableColumnHeader>Open</DataTableColumnHeader>
                  </DataTableRow>
                </DataTableHead>
                <DataTableBody>
                  {filtered.map((p) => {
                    const type = String(p.programType ?? 'UNKNOWN');
                    const trackerFlow = type === 'WITH_REGISTRATION';
                    return (
                      <DataTableRow key={p.id}>
                        <DataTableCell>
                          <span data-test={`program-${p.id}`}>{p.displayName}</span>
                        </DataTableCell>
                        <DataTableCell>
                          <StatusPill tone={trackerFlow ? 'info' : 'neutral'}>
                            <span data-test={`program-type-${p.id}`}>{type}</span>
                          </StatusPill>
                        </DataTableCell>
                        <DataTableCell>
                          <Link
                            to={trackerFlow ? `/tracker/${p.id}/search` : `/programs/${p.id}/events`}
                            data-test={`program-open-${p.id}`}
                          >
                            {trackerFlow ? 'Tracker' : 'Events'}
                          </Link>
                        </DataTableCell>
                      </DataTableRow>
                    );
                  })}
                </DataTableBody>
              </DataTable>
            )}
          </>
        )}
      </ScreenCard>
    </div>
  );
}
