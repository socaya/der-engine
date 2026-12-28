import { useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import {
  DataTable, DataTableBody, DataTableCell, DataTableColumnHeader, DataTableHead, DataTableRow,
} from '@dhis2/ui';
import * as edgeApi from '../api/edgeApi';
import type { MetadataListItem } from '../api/edgeApi';
import { ScreenCard, StatusPill } from '../shell/ScreenCard';
import { EmptyBlock, ErrorBlock, LoadingBlock, OfflineBanner } from '../components/ScreenStates';

export interface AggregateDatasetPickerProps {
  readonly api?: Pick<typeof edgeApi, 'metadataList' | 'health'>;
}

/**
 * DC-06 — Aggregate entry dataset picker. Enumerates the DER mirror's
 * aggregate datasets so the operator can start a reporting pass. Honours
 * the required UI states per `docs/ui/screens/DC-06.md`.
 */
export function AggregateDatasetPicker(
  { api = edgeApi }: AggregateDatasetPickerProps = {},
): JSX.Element {
  const [datasets, setDatasets] = useState<MetadataListItem[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [offline, setOffline] = useState(false);
  const [query, setQuery] = useState('');

  useEffect(() => {
    let cancelled = false;
    (async () => {
      try {
        const health = await api.health();
        if (!cancelled && health.dhis2Integrated === false) {
          setOffline(true);
        }
        const resp = await api.metadataList('dataSets');
        if (cancelled) {
          return;
        }
        const items = (resp.dataSets ?? resp.items ?? []) as MetadataListItem[];
        setDatasets(items);
      } catch (err) {
        if (!cancelled) {
          setError(err instanceof Error ? err.message : String(err));
        }
      }
    })().catch(() => undefined);
    return () => {
      cancelled = true;
    };
  }, [api]);

  const filtered = useMemo(() => {
    if (!datasets) return [];
    const needle = query.trim().toLowerCase();
    if (!needle) return datasets;
    return datasets.filter((ds) =>
      ds.displayName.toLowerCase().includes(needle)
      || ds.id.toLowerCase().includes(needle));
  }, [datasets, query]);

  if (error) {
    return (
      <ErrorBlock title="Could not load datasets" testId="aggregate-datasets-error">
        {error}
      </ErrorBlock>
    );
  }
  if (datasets === null) {
    return <LoadingBlock testId="aggregate-datasets-loading" />;
  }
  return (
    <div className="der-aggregate-datasets">
      <ScreenCard
        title={<span data-test="aggregate-datasets-heading">Aggregate reporting</span>}
        actions={
          <StatusPill tone={offline ? 'warning' : 'info'}>
            {datasets.length} dataset{datasets.length === 1 ? '' : 's'}
          </StatusPill>
        }
      >
        <p style={{ marginTop: 0, color: 'var(--der-ink-500)' }}>
          Select a dataset to open the entry grid.
        </p>
        {offline && <OfflineBanner testId="aggregate-datasets-offline" />}
        {datasets.length === 0 ? (
          <EmptyBlock
            title="No datasets available"
            testId="aggregate-datasets-empty"
          >
            Run a metadata sync (admin) to populate datasets.
          </EmptyBlock>
        ) : (
          <>
            <div className="der-picker-toolbar">
              <input
                type="search"
                className="der-picker-filter"
                data-test="aggregate-datasets-filter"
                placeholder="Filter datasets…"
                aria-label="Filter datasets"
                value={query}
                onChange={(e) => setQuery(e.target.value)}
              />
            </div>
            {filtered.length === 0 ? (
              <EmptyBlock
                title="No matching datasets"
                testId="aggregate-datasets-no-match"
              >
                No datasets match &ldquo;{query.trim()}&rdquo;.
              </EmptyBlock>
            ) : (
              <DataTable>
                <DataTableHead>
                  <DataTableRow>
                    <DataTableColumnHeader>Dataset</DataTableColumnHeader>
                    <DataTableColumnHeader>Action</DataTableColumnHeader>
                  </DataTableRow>
                </DataTableHead>
                <DataTableBody>
                  {filtered.map((ds) => (
                    <DataTableRow key={ds.id}>
                      <DataTableCell>
                        <span data-test={`aggregate-dataset-${ds.id}`}>{ds.displayName}</span>
                      </DataTableCell>
                      <DataTableCell>
                        <Link
                          to={`/aggregate/entry?dataSet=${ds.id}`}
                          data-test={`aggregate-dataset-open-${ds.id}`}
                        >
                          Open
                        </Link>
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
