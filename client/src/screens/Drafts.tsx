import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { Button, DataTable, DataTableBody, DataTableCell, DataTableColumnHeader, DataTableHead, DataTableRow } from '@dhis2/ui';
import * as edgeApi from '../api/edgeApi';
import type { DraftRow } from '../api/edgeApi';
import { EmptyBlock, ErrorBlock, LoadingBlock, OfflineBanner } from '../components/ScreenStates';

/** Resolves the deep-link app that owns a given draft kind. ForwardToApp
 *  already preserves the ?draftId= query across the /apps/* redirect,
 *  so these targets land in the app with the draft id in search. */
function resumeHref(kind: string, draftId: string): string {
  const q = `?draftId=${encodeURIComponent(draftId)}`;
  if (kind === 'aggregate') return `/apps/data-entry${q}`;
  return `/apps/capture${q}`;
}

export interface DraftsProps {
  readonly api?: Pick<typeof edgeApi, 'listDrafts' | 'deleteDraft'>;
}

/** DC-17 — list the signed-in user's drafts. */
export function Drafts({ api = edgeApi }: DraftsProps = {}): JSX.Element {
  const [drafts, setDrafts] = useState<DraftRow[] | null>(null);
  const [error, setError] = useState<string | null>(null);

  async function reload(): Promise<void> {
    try {
      const resp = await api.listDrafts();
      setDrafts(resp.drafts);
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    }
  }

  // reload closes over api; exhaustive-deps would want reload itself,
  // but that creates a new function identity each render. Depending
  // on api alone is correct — the reload body only references api.
  // eslint-disable-next-line react-hooks/exhaustive-deps
  useEffect(() => { reload().catch(() => undefined); }, [api]);

  async function remove(draftId: string): Promise<void> {
    try {
      await api.deleteDraft(draftId);
      await reload();
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    }
  }

  if (error) return <ErrorBlock title="Drafts error" testId="drafts-error">{error}</ErrorBlock>;
  if (drafts === null) return <LoadingBlock testId="drafts-loading" />;

  return (
    <div className="der-drafts">
      <h1 data-test="drafts-heading">My drafts</h1>
      <OfflineBanner testId="drafts-offline" />
      {drafts.length === 0 ? (
        <EmptyBlock title="No drafts" testId="drafts-empty">
          Drafts you save while filling in events / enrolments show up here.
        </EmptyBlock>
      ) : (
        <DataTable>
          <DataTableHead>
            <DataTableRow>
              <DataTableColumnHeader>Title</DataTableColumnHeader>
              <DataTableColumnHeader>Kind</DataTableColumnHeader>
              <DataTableColumnHeader>Updated</DataTableColumnHeader>
              <DataTableColumnHeader>Action</DataTableColumnHeader>
            </DataTableRow>
          </DataTableHead>
          <DataTableBody>
            {drafts.map((d) => (
              <DataTableRow key={d.draftId}>
                <DataTableCell>
                  <span data-test={`draft-title-${d.draftId}`}>{d.title}</span>
                </DataTableCell>
                <DataTableCell>{d.kind}</DataTableCell>
                <DataTableCell>{d.updatedAt}</DataTableCell>
                <DataTableCell>
                  <span style={{ display: 'inline-flex', gap: 8 }}>
                    <Link to={resumeHref(d.kind, d.draftId)}
                          data-test={`draft-resume-${d.draftId}`}
                          style={{
                            display: 'inline-flex', alignItems: 'center',
                            padding: '4px 10px', borderRadius: 4,
                            background: 'var(--dhis2-primary, #2c6693)',
                            color: '#fff', fontWeight: 600, fontSize: 13,
                            textDecoration: 'none',
                          }}>
                      Resume
                    </Link>
                    <Button
                      small
                      destructive
                      dataTest={`draft-delete-${d.draftId}`}
                      onClick={() => { remove(d.draftId).catch(() => undefined); }}
                    >
                      Discard
                    </Button>
                  </span>
                </DataTableCell>
              </DataTableRow>
            ))}
          </DataTableBody>
        </DataTable>
      )}
    </div>
  );
}
