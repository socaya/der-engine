import { useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import {
  DataTable,
  DataTableBody,
  DataTableCell,
  DataTableColumnHeader,
  DataTableHead,
  DataTableRow,
} from '@dhis2/ui';
import * as edgeApi from '../api/edgeApi';
import type { MetadataListItem } from '../api/edgeApi';
import { EmptyBlock, ErrorBlock, LoadingBlock, OfflineBanner } from '../components/ScreenStates';

export interface AggregateDatasetPickerProps {
  readonly api?: Pick<typeof edgeApi, 'metadataList' | 'health'>;
}

interface DatasetItem extends MetadataListItem {
  readonly periodType?: string;
}

/**
 * DC-06 — Aggregate entry dataset picker (`/aggregate/datasets`).
 * Full-width, soft editorial layout enumerating the DER mirror's aggregate
 * datasets so the operator can open an offline-capable reporting grid.
 */
export function AggregateDatasetPicker(
  { api = edgeApi }: AggregateDatasetPickerProps = {},
): JSX.Element {
  const [datasets, setDatasets] = useState<DatasetItem[] | null>(null);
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
        if (cancelled) return;
        const items = (resp.dataSets ?? resp.items ?? []) as DatasetItem[];
        setDatasets(items);
      } catch (err) {
        if (!cancelled) {
          setError(err instanceof Error ? err.message : String(err));
        }
      }
    })().catch(() => undefined);
    return () => { cancelled = true; };
  }, [api]);

  const filtered = useMemo(() => {
    if (!datasets) return [];
    const needle = query.trim().toLowerCase();
    if (!needle) return datasets;
    return datasets.filter((ds) =>
      ds.displayName.toLowerCase().includes(needle)
      || ds.id.toLowerCase().includes(needle)
      || (ds.periodType ?? '').toLowerCase().includes(needle));
  }, [datasets, query]);

  if (error) {
    return (
      <div className="der-pro-page">
        <ErrorBlock title="Could not load datasets" testId="aggregate-datasets-error">
          {error}
        </ErrorBlock>
      </div>
    );
  }
  if (datasets === null) {
    return <LoadingBlock testId="aggregate-datasets-loading" />;
  }

  return (
    <div className="der-pro-page">
      <header className="der-pro-header">
        <div className="der-pro-header__text">
          <div className="der-pro-header__title-row">
            <h1 className="der-pro-header__title" data-test="aggregate-datasets-heading">
              Aggregate reporting
            </h1>
            <span className={`der-pill ${offline ? 'der-pill--warn' : 'der-pill--info'}`}>
              {datasets.length} dataset{datasets.length === 1 ? '' : 's'}
            </span>
          </div>
          <p className="der-pro-header__sub">
            Select a mirrored DHIS2 dataset to open the reporting entry grid. Entries are
            saved locally on the edge first and synchronised to central DHIS2 automatically.
          </p>
        </div>
      </header>

      {offline && <OfflineBanner testId="aggregate-datasets-offline" />}

      {datasets.length === 0 ? (
        <EmptyBlock title="No datasets available" testId="aggregate-datasets-empty">
          Run a metadata sync from the DER Admin Console to populate datasets.
        </EmptyBlock>
      ) : (
        <section className="der-panel">
          <div className="der-toolbar">
            <div className="der-toolbar__left">
              <input
                type="search"
                className="der-search-input"
                data-test="aggregate-datasets-filter"
                placeholder="Filter by dataset name, period type, or ID…"
                aria-label="Filter datasets"
                value={query}
                onChange={(e) => setQuery(e.target.value)}
              />
            </div>
            <span style={{ fontSize: 13, color: 'var(--der-ink-500)' }}>
              Showing {filtered.length} of {datasets.length}
            </span>
          </div>

          {filtered.length === 0 ? (
            <EmptyBlock title="No matching datasets" testId="aggregate-datasets-no-match">
              No datasets match &ldquo;{query.trim()}&rdquo;.
            </EmptyBlock>
          ) : (
            <DataTable>
              <DataTableHead>
                <DataTableRow>
                  <DataTableColumnHeader>Dataset</DataTableColumnHeader>
                  <DataTableColumnHeader>Period type</DataTableColumnHeader>
                  <DataTableColumnHeader>Dataset ID</DataTableColumnHeader>
                  <DataTableColumnHeader>Action</DataTableColumnHeader>
                </DataTableRow>
              </DataTableHead>
              <DataTableBody>
                {filtered.map((ds) => (
                  <DataTableRow key={ds.id}>
                    <DataTableCell>
                      <Link
                        to={`/aggregate/entry?dataSet=${ds.id}`}
                        className="der-row-link"
                        style={{ color: 'var(--der-ink-900)', fontWeight: 500 }}
                        data-test={`aggregate-dataset-${ds.id}`}
                      >
                        {ds.displayName}
                      </Link>
                    </DataTableCell>
                    <DataTableCell>{ds.periodType ?? '—'}</DataTableCell>
                    <DataTableCell>
                      <span className="der-code-chip">{ds.id}</span>
                    </DataTableCell>
                    <DataTableCell>
                      <Link
                        to={`/aggregate/entry?dataSet=${ds.id}`}
                        className="der-row-link"
                        data-test={`aggregate-dataset-open-${ds.id}`}
                      >
                        Open →
                      </Link>
                    </DataTableCell>
                  </DataTableRow>
                ))}
              </DataTableBody>
            </DataTable>
          )}
        </section>
      )}
    </div>
  );
}
