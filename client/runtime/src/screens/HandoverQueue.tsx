import { useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import {
  appDisplayLabel,
  approveHandoverRun,
  domainLabel,
  formatRelativeTime,
  markHandoverOpened,
  rejectHandoverRun,
  useDomainHandovers,
  type DataDomain,
  type HandoverItem,
} from '../handovers/handoverService';

type ViewTab = 'incoming' | 'tracking' | 'approvals';

/**
 * Full-width dedicated Handover & Queue workspace (`/handovers`).
 * Replaces the overlay drawer and legacy standalone "Workflow Capture" app.
 * Filterable by data domain (All | Aggregate | Events | Tracker), with
 * one-click deep-links into DHIS2 Capture, Data Entry, eRegisters, MU HIV Tracker,
 * and DER Capture.
 */
export function HandoverQueue(): JSX.Element {
  const navigate = useNavigate();
  const [domainFilter, setDomainFilter] = useState<'ALL' | DataDomain>('ALL');
  const [tab, setTab] = useState<ViewTab>('incoming');
  const [busyRunId, setBusyRunId] = useState<string | null>(null);

  const snap = useDomainHandovers(domainFilter === 'ALL' ? null : [domainFilter]);

  const handleOpen = (item: HandoverItem): void => {
    void markHandoverOpened(item.handoverId);
    navigate(item.deepLinkUrl || `/apps/${item.targetAppKey}`);
  };

  const handleApprove = async (runId: string): Promise<void> => {
    setBusyRunId(runId);
    await approveHandoverRun(runId);
    setBusyRunId(null);
    await snap.refresh();
  };

  const handleReject = async (runId: string): Promise<void> => {
    setBusyRunId(runId);
    await rejectHandoverRun(runId, 'Returned for correction');
    setBusyRunId(null);
    await snap.refresh();
  };

  const tabStyle = (active: boolean): React.CSSProperties => ({
    padding: '8px 14px',
    fontSize: 12,
    fontWeight: active ? 600 : 500,
    background: 'transparent',
    border: 'none',
    borderBottom: active ? '2px solid #0b5cab' : '2px solid transparent',
    color: active ? '#0f172a' : '#64748b',
    cursor: 'pointer',
  });

  const domainBtnStyle = (active: boolean): React.CSSProperties => ({
    padding: '5px 10px',
    fontSize: 12,
    fontWeight: active ? 600 : 400,
    background: active ? '#0f172a' : '#ffffff',
    color: active ? '#ffffff' : '#334155',
    border: '1px solid #cbd5e1',
    cursor: 'pointer',
  });

  return (
    <div style={{ padding: '16px 24px', maxWidth: 1280, margin: '0 auto' }} data-test="handover-queue-page">
      <div style={{
        display: 'flex',
        alignItems: 'center',
        justifyContent: 'space-between',
        flexWrap: 'wrap',
        gap: 12,
        paddingBottom: 10,
        borderBottom: '1px solid #e2e8f0',
        marginBottom: 12,
      }}>
        <div>
          <h1 style={{ margin: 0, fontSize: 18, fontWeight: 600, color: '#0f172a' }}>
            Queue &amp; Handovers
          </h1>
        </div>
        <div style={{ display: 'flex', alignItems: 'center', gap: 6, flexWrap: 'wrap' }}>
          <button type="button" style={domainBtnStyle(domainFilter === 'ALL')}
                  data-test="handovers-filter-all"
                  onClick={() => setDomainFilter('ALL')}>
            All
          </button>
          <button type="button" style={domainBtnStyle(domainFilter === 'AGGREGATE')}
                  data-test="handovers-filter-aggregate"
                  onClick={() => setDomainFilter('AGGREGATE')}>
            Aggregate ({snap.countsByDomain.AGGREGATE})
          </button>
          <button type="button" style={domainBtnStyle(domainFilter === 'EVENT')}
                  data-test="handovers-filter-event"
                  onClick={() => setDomainFilter('EVENT')}>
            Events ({snap.countsByDomain.EVENT})
          </button>
          <button type="button" style={domainBtnStyle(domainFilter === 'TRACKER')}
                  data-test="handovers-filter-tracker"
                  onClick={() => setDomainFilter('TRACKER')}>
            Tracker ({snap.countsByDomain.TRACKER})
          </button>
          <button type="button"
                  onClick={() => { void snap.refresh(); }}
                  style={{
                    marginLeft: 6, background: '#ffffff', border: '1px solid #cbd5e1',
                    padding: '5px 10px', fontSize: 12, color: '#334155', cursor: 'pointer',
                  }}>
            Refresh
          </button>
        </div>
      </div>

      <div style={{
        display: 'flex',
        alignItems: 'center',
        justifyContent: 'space-between',
        borderBottom: '1px solid #e2e8f0',
        marginBottom: 12,
      }}>
        <div role="tablist" style={{ display: 'flex', gap: 4 }}>
          <button type="button" role="tab" aria-selected={tab === 'incoming'}
                  data-test="handover-tab-incoming"
                  style={tabStyle(tab === 'incoming')}
                  onClick={() => setTab('incoming')}>
            Incoming ({snap.incoming.length})
          </button>
          <button type="button" role="tab" aria-selected={tab === 'tracking'}
                  data-test="handover-tab-tracking"
                  style={tabStyle(tab === 'tracking')}
                  onClick={() => setTab('tracking')}>
            Tracking ({snap.tracking.length})
          </button>
          {snap.canApprove && (
            <button type="button" role="tab" aria-selected={tab === 'approvals'}
                    data-test="handover-tab-approvals"
                    style={tabStyle(tab === 'approvals')}
                    onClick={() => setTab('approvals')}>
              Approvals ({snap.approvals.length})
            </button>
          )}
        </div>
        <div style={{ fontSize: 12, color: '#64748b' }}>
          Transport: <strong>{snap.source === 'LAN' ? 'LAN Edge + P2P Mesh' : 'Offline P2P Vault'}</strong>
          {' · '}
          <Link to="/peers" style={{ color: '#0b5cab', textDecoration: 'none' }}>Peer connections</Link>
        </div>
      </div>

      {snap.loading ? (
        <div style={{ padding: 16, fontSize: 13, color: '#64748b' }}>Loading handovers…</div>
      ) : tab === 'incoming' ? (
        snap.incoming.length === 0 && snap.queuedOffline.length === 0 ? (
          <div style={{ padding: 20, border: '1px solid #e2e8f0', fontSize: 13, color: '#64748b' }}
               data-test="handover-empty-incoming">
            No incoming handovers waiting for this workstation.
          </div>
        ) : (
          <table style={{ width: '100%', borderCollapse: 'collapse', fontSize: 13, border: '1px solid #e2e8f0' }}>
            <thead>
              <tr style={{ borderBottom: '1px solid #cbd5e1', textAlign: 'left', color: '#64748b', fontSize: 11 }}>
                <th style={{ padding: '8px 12px' }}>Domain</th>
                <th style={{ padding: '8px 12px' }}>Record</th>
                <th style={{ padding: '8px 12px' }}>Workflow</th>
                <th style={{ padding: '8px 12px' }}>Step Due</th>
                <th style={{ padding: '8px 12px' }}>Transport</th>
                <th style={{ padding: '8px 12px' }}>Updated</th>
                <th style={{ padding: '8px 12px', textAlign: 'right' }}>Action</th>
              </tr>
            </thead>
            <tbody>
              {snap.incoming.map((item) => (
                <tr key={item.handoverId} style={{ borderBottom: '1px solid #f1f5f9' }}
                    data-test={`handover-row-${item.handoverId}`}>
                  <td style={{ padding: '8px 12px', fontSize: 11, fontWeight: 600, color: '#334155' }}>
                    {domainLabel(item.dataDomain)}
                  </td>
                  <td style={{ padding: '8px 12px', fontWeight: 500, color: '#0f172a' }}>
                    {item.subjectLabel}
                  </td>
                  <td style={{ padding: '8px 12px', color: '#334155' }}>{item.workflowName}</td>
                  <td style={{ padding: '8px 12px', color: '#334155' }}>
                    {item.stepName}
                    {item.note && <span style={{ display: 'block', fontSize: 11, color: '#991b1b' }}>{item.note}</span>}
                  </td>
                  <td style={{ padding: '8px 12px', fontSize: 11, color: '#475569' }}>{item.transport}</td>
                  <td style={{ padding: '8px 12px', fontSize: 11, color: '#64748b' }}>
                    {formatRelativeTime(item.updatedAt)}
                  </td>
                  <td style={{ padding: '8px 12px', textAlign: 'right', whiteSpace: 'nowrap' }}>
                    <button type="button"
                            data-test={`handover-open-${item.handoverId}`}
                            onClick={() => handleOpen(item)}
                            style={{
                              background: '#0b5cab', color: '#ffffff', border: 'none',
                              padding: '5px 10px', fontSize: 12, cursor: 'pointer',
                            }}>
                      Open in {appDisplayLabel(item.targetAppKey)}
                    </button>
                  </td>
                </tr>
              ))}
              {snap.queuedOffline.map((q) => (
                <tr key={q.id} style={{ borderBottom: '1px solid #f1f5f9' }}>
                  <td style={{ padding: '8px 12px', fontSize: 11, fontWeight: 600, color: '#334155' }}>
                    {q.kind.toUpperCase()}
                  </td>
                  <td style={{ padding: '8px 12px', color: '#0f172a' }}>Offline queue #{String(q.id)}</td>
                  <td style={{ padding: '8px 12px', color: '#64748b' }}>{q.method} {q.url}</td>
                  <td style={{ padding: '8px 12px', color: '#64748b' }}>Pending drain</td>
                  <td style={{ padding: '8px 12px', fontSize: 11, color: '#475569' }}>OFFLINE_QUEUE</td>
                  <td style={{ padding: '8px 12px', fontSize: 11, color: '#64748b' }}>
                    {formatRelativeTime(new Date(q.createdAt).toISOString())}
                  </td>
                  <td style={{ padding: '8px 12px', textAlign: 'right' }}>
                    <Link to="/queue" style={{ color: '#0b5cab', fontSize: 12, textDecoration: 'none' }}>
                      Offline queue →
                    </Link>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )
      ) : tab === 'tracking' ? (
        snap.tracking.length === 0 ? (
          <div style={{ padding: 20, border: '1px solid #e2e8f0', fontSize: 13, color: '#64748b' }}>
            No tracked handovers yet.
          </div>
        ) : (
          <table style={{ width: '100%', borderCollapse: 'collapse', fontSize: 13, border: '1px solid #e2e8f0' }}>
            <thead>
              <tr style={{ borderBottom: '1px solid #cbd5e1', textAlign: 'left', color: '#64748b', fontSize: 11 }}>
                <th style={{ padding: '8px 12px' }}>Domain</th>
                <th style={{ padding: '8px 12px' }}>Record</th>
                <th style={{ padding: '8px 12px' }}>Workflow</th>
                <th style={{ padding: '8px 12px' }}>Step</th>
                <th style={{ padding: '8px 12px' }}>Transport</th>
                <th style={{ padding: '8px 12px' }}>Status</th>
                <th style={{ padding: '8px 12px', textAlign: 'right' }}>Updated</th>
              </tr>
            </thead>
            <tbody>
              {snap.tracking.map((item) => (
                <tr key={item.handoverId} style={{ borderBottom: '1px solid #f1f5f9' }}>
                  <td style={{ padding: '8px 12px', fontSize: 11, fontWeight: 600 }}>{domainLabel(item.dataDomain)}</td>
                  <td style={{ padding: '8px 12px', fontWeight: 500 }}>{item.subjectLabel}</td>
                  <td style={{ padding: '8px 12px' }}>{item.workflowName}</td>
                  <td style={{ padding: '8px 12px' }}>{item.stepName}</td>
                  <td style={{ padding: '8px 12px', fontSize: 11 }}>{item.transport}</td>
                  <td style={{ padding: '8px 12px', fontSize: 12 }}>{item.status}</td>
                  <td style={{ padding: '8px 12px', textAlign: 'right', fontSize: 11, color: '#64748b' }}>
                    {formatRelativeTime(item.updatedAt)}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )
      ) : (
        snap.approvals.length === 0 ? (
          <div style={{ padding: 20, border: '1px solid #e2e8f0', fontSize: 13, color: '#64748b' }}>
            No completed runs awaiting approval.
          </div>
        ) : (
          <table style={{ width: '100%', borderCollapse: 'collapse', fontSize: 13, border: '1px solid #e2e8f0' }}>
            <thead>
              <tr style={{ borderBottom: '1px solid #cbd5e1', textAlign: 'left', color: '#64748b', fontSize: 11 }}>
                <th style={{ padding: '8px 12px' }}>Workflow</th>
                <th style={{ padding: '8px 12px' }}>Record</th>
                <th style={{ padding: '8px 12px' }}>Target</th>
                <th style={{ padding: '8px 12px', textAlign: 'right' }}>Decision</th>
              </tr>
            </thead>
            <tbody>
              {snap.approvals.map((a) => (
                <tr key={a.runId} style={{ borderBottom: '1px solid #f1f5f9' }}>
                  <td style={{ padding: '8px 12px', fontWeight: 500 }}>{a.workflowName}</td>
                  <td style={{ padding: '8px 12px' }}>{a.businessKey}</td>
                  <td style={{ padding: '8px 12px', fontSize: 12, color: '#475569' }}>{a.boundMetadataKind}</td>
                  <td style={{ padding: '8px 12px', textAlign: 'right', whiteSpace: 'nowrap' }}>
                    <button type="button" disabled={busyRunId === a.runId}
                            onClick={() => { void handleApprove(a.runId); }}
                            style={{
                              background: '#0b5cab', color: '#ffffff', border: 'none',
                              padding: '4px 10px', fontSize: 12, marginRight: 6, cursor: 'pointer',
                            }}>
                      Approve
                    </button>
                    <button type="button" disabled={busyRunId === a.runId}
                            onClick={() => { void handleReject(a.runId); }}
                            style={{
                              background: '#ffffff', color: '#334155', border: '1px solid #cbd5e1',
                              padding: '4px 10px', fontSize: 12, cursor: 'pointer',
                            }}>
                      Return
                    </button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )
      )}
    </div>
  );
}
