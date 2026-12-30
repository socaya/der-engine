import { useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import {
  appDisplayLabel,
  domainLabel,
  formatRelativeTime,
  markHandoverOpened,
  useDomainHandovers,
  type DataDomain,
  type HandoverItem,
} from './handoverService';

export interface DomainHandoverBarProps {
  /** Data domains to display. Omit or pass `null` to show all domains with filter tabs (Home page). */
  readonly domains?: readonly DataDomain[] | null;
  /** Compact 1-row collapsible header strip for embedded capture apps (`AppHost`). */
  readonly compact?: boolean;
  /** Optional heading override. */
  readonly title?: string;
}

/**
 * Contextual, non-overlay inline Handovers & Queue component.
 *
 * Renders directly inside:
 *   - Home (`/`) with All | Aggregate | Events | Tracker domain tabs
 *   - Aggregate reporting (`domains={['AGGREGATE']}`)
 *   - Programs / Capture (`domains={['EVENT', 'TRACKER']}`)
 *   - Mounted DHIS2/DER capture apps (`compact` collapsible 34px bar)
 */
export function DomainHandoverBar({
  domains = null,
  compact = false,
  title,
}: DomainHandoverBarProps): JSX.Element {
  const navigate = useNavigate();
  const [selectedTab, setSelectedTab] = useState<'ALL' | DataDomain>('ALL');
  const [expanded, setExpanded] = useState(!compact);

  const effectiveDomains: readonly DataDomain[] | null = domains
    ? domains
    : (selectedTab === 'ALL' ? null : [selectedTab]);

  const snap = useDomainHandovers(effectiveDomains);
  const showTabs = domains === null;

  const heading = title ?? (
    domains && domains.length === 1
      ? `${domainLabel(domains[0])} queue & handovers`
      : domains && domains.length > 1
        ? `${domains.map(domainLabel).join(' & ')} queue & handovers`
        : 'Queue & handovers'
  );

  const handleOpen = (item: HandoverItem): void => {
    void markHandoverOpened(item.handoverId);
    navigate(item.deepLinkUrl || `/apps/${item.targetAppKey}`);
  };

  if (compact) {
    return (
      <div
        data-test="der-domain-handover-strip"
        style={{
          borderBottom: '1px solid #cbd5e1',
          background: '#f8fafc',
          fontSize: 12,
        }}>
        <div style={{
          display: 'flex',
          alignItems: 'center',
          justifyContent: 'space-between',
          padding: '6px 14px',
          gap: 12,
        }}>
          <div style={{ display: 'flex', alignItems: 'center', gap: 12, flexWrap: 'wrap' }}>
            <strong style={{ fontSize: 12, color: '#0f172a', fontWeight: 600 }}>{heading}</strong>
            <span style={{ color: '#334155' }}>
              Incoming: <strong>{snap.incoming.length}</strong>
            </span>
            <span style={{ color: '#334155' }}>
              Offline queue: <strong>{snap.queuedOffline.length}</strong>
            </span>
            <span style={{ color: '#64748b', fontSize: 11 }}>
              {snap.source === 'LAN' ? 'LAN + P2P' : 'Offline P2P Vault'}
            </span>
          </div>
          <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
            {snap.incoming.length > 0 && (
              <button
                type="button"
                data-test="der-strip-toggle"
                onClick={() => setExpanded((v) => !v)}
                style={{
                  background: '#ffffff',
                  border: '1px solid #cbd5e1',
                  padding: '2px 8px',
                  fontSize: 11,
                  color: '#0f172a',
                  cursor: 'pointer',
                }}>
                {expanded ? 'Hide items' : `Show ${snap.incoming.length}`}
              </button>
            )}
            <Link
              to="/handovers"
              style={{ color: '#0b5cab', fontSize: 11, textDecoration: 'none', fontWeight: 500 }}>
              All handovers →
            </Link>
          </div>
        </div>
        {expanded && snap.incoming.length > 0 && (
          <div style={{ borderTop: '1px solid #e2e8f0', background: '#ffffff', padding: '0 14px' }}>
            <table style={{ width: '100%', borderCollapse: 'collapse', fontSize: 12 }}>
              <tbody>
                {snap.incoming.slice(0, 5).map((item) => (
                  <tr key={item.handoverId} style={{ borderBottom: '1px solid #f1f5f9' }}>
                    <td style={{ padding: '6px 4px', fontWeight: 500, color: '#0f172a' }}>
                      {item.subjectLabel}
                    </td>
                    <td style={{ padding: '6px 8px', color: '#475569' }}>
                      {item.workflowName} · {item.stepName}
                    </td>
                    <td style={{ padding: '6px 8px', color: '#64748b', fontSize: 11 }}>
                      {item.transport} · {formatRelativeTime(item.updatedAt)}
                    </td>
                    <td style={{ padding: '6px 4px', textAlign: 'right' }}>
                      <button
                        type="button"
                        onClick={() => handleOpen(item)}
                        style={{
                          background: '#0b5cab', color: '#ffffff', border: 'none',
                          padding: '3px 9px', fontSize: 11, cursor: 'pointer',
                        }}>
                        Open in {appDisplayLabel(item.targetAppKey)}
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </div>
    );
  }

  const tabStyle = (active: boolean): React.CSSProperties => ({
    padding: '6px 10px',
    fontSize: 12,
    fontWeight: active ? 600 : 500,
    background: 'transparent',
    border: 'none',
    borderBottom: active ? '2px solid #0b5cab' : '2px solid transparent',
    color: active ? '#0f172a' : '#64748b',
    cursor: 'pointer',
  });

  return (
    <section
      data-test="der-domain-handover-panel"
      style={{
        border: '1px solid #cbd5e1',
        background: '#ffffff',
        marginBottom: 16,
      }}>
      <div style={{
        display: 'flex',
        alignItems: 'center',
        justifyContent: 'space-between',
        padding: '10px 14px',
        borderBottom: '1px solid #e2e8f0',
        flexWrap: 'wrap',
        gap: 8,
      }}>
        <div style={{ display: 'flex', alignItems: 'center', gap: 14 }}>
          <strong style={{ fontSize: 13, color: '#0f172a' }}>{heading}</strong>
          <span style={{ fontSize: 12, color: '#475569' }}>
            Incoming: <strong>{snap.incoming.length}</strong> · Queued offline: <strong>{snap.queuedOffline.length}</strong>
          </span>
        </div>
        <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
          <button
            type="button"
            onClick={() => { void snap.refresh(); }}
            style={{
              background: 'transparent', border: '1px solid #cbd5e1',
              padding: '3px 8px', fontSize: 11, color: '#334155', cursor: 'pointer',
            }}>
            Refresh
          </button>
          <Link
            to="/handovers"
            data-test="der-handover-panel-all-link"
            style={{ fontSize: 12, color: '#0b5cab', textDecoration: 'none', fontWeight: 500 }}>
            Open full queue →
          </Link>
        </div>
      </div>

      {showTabs && (
        <div
          role="tablist"
          aria-label="Filter handovers by data type"
          style={{ display: 'flex', gap: 4, padding: '0 10px', borderBottom: '1px solid #e2e8f0' }}>
          <button type="button" role="tab" aria-selected={selectedTab === 'ALL'}
                  data-test="handover-domain-all"
                  style={tabStyle(selectedTab === 'ALL')}
                  onClick={() => setSelectedTab('ALL')}>
            All
          </button>
          <button type="button" role="tab" aria-selected={selectedTab === 'AGGREGATE'}
                  data-test="handover-domain-aggregate"
                  style={tabStyle(selectedTab === 'AGGREGATE')}
                  onClick={() => setSelectedTab('AGGREGATE')}>
            Aggregate ({snap.countsByDomain.AGGREGATE})
          </button>
          <button type="button" role="tab" aria-selected={selectedTab === 'EVENT'}
                  data-test="handover-domain-event"
                  style={tabStyle(selectedTab === 'EVENT')}
                  onClick={() => setSelectedTab('EVENT')}>
            Events ({snap.countsByDomain.EVENT})
          </button>
          <button type="button" role="tab" aria-selected={selectedTab === 'TRACKER'}
                  data-test="handover-domain-tracker"
                  style={tabStyle(selectedTab === 'TRACKER')}
                  onClick={() => setSelectedTab('TRACKER')}>
            Tracker ({snap.countsByDomain.TRACKER})
          </button>
        </div>
      )}

      {snap.loading ? (
        <div style={{ padding: '12px 14px', fontSize: 12, color: '#64748b' }}>Loading handovers…</div>
      ) : snap.incoming.length === 0 && snap.queuedOffline.length === 0 ? (
        <div style={{ padding: '12px 14px', fontSize: 12, color: '#64748b' }}
             data-test="der-domain-handover-empty">
          No pending handovers or offline queued items for this view.
        </div>
      ) : (
        <table style={{ width: '100%', borderCollapse: 'collapse', fontSize: 13 }}>
          <thead>
            <tr style={{ borderBottom: '1px solid #e2e8f0', textAlign: 'left', color: '#64748b', fontSize: 11 }}>
              <th style={{ padding: '7px 14px' }}>Type</th>
              <th style={{ padding: '7px 10px' }}>Record</th>
              <th style={{ padding: '7px 10px' }}>Workflow / Step</th>
              <th style={{ padding: '7px 10px' }}>Transport</th>
              <th style={{ padding: '7px 14px', textAlign: 'right' }}>Action</th>
            </tr>
          </thead>
          <tbody>
            {snap.incoming.slice(0, 8).map((item) => (
              <tr key={item.handoverId} style={{ borderBottom: '1px solid #f1f5f9' }}
                  data-test={`domain-handover-row-${item.handoverId}`}>
                <td style={{ padding: '7px 14px', fontSize: 11, color: '#475569', fontWeight: 600 }}>
                  {domainLabel(item.dataDomain)}
                </td>
                <td style={{ padding: '7px 10px', fontWeight: 500, color: '#0f172a' }}>
                  {item.subjectLabel}
                </td>
                <td style={{ padding: '7px 10px', color: '#334155' }}>
                  {item.workflowName} · {item.stepName}
                </td>
                <td style={{ padding: '7px 10px', fontSize: 11, color: '#64748b' }}>
                  {item.transport} · {formatRelativeTime(item.updatedAt)}
                </td>
                <td style={{ padding: '7px 14px', textAlign: 'right', whiteSpace: 'nowrap' }}>
                  <button
                    type="button"
                    data-test={`domain-handover-open-${item.handoverId}`}
                    onClick={() => handleOpen(item)}
                    style={{
                      background: '#0b5cab', color: '#ffffff', border: 'none',
                      padding: '4px 10px', fontSize: 12, cursor: 'pointer',
                    }}>
                    Open in {appDisplayLabel(item.targetAppKey)}
                  </button>
                </td>
              </tr>
            ))}
            {snap.queuedOffline.slice(0, 4).map((q) => (
              <tr key={q.id} style={{ borderBottom: '1px solid #f1f5f9' }}>
                <td style={{ padding: '7px 14px', fontSize: 11, color: '#475569', fontWeight: 600 }}>
                  {q.kind.toUpperCase()}
                </td>
                <td style={{ padding: '7px 10px', color: '#0f172a' }}>
                  Queued offline submission (#{String(q.id)})
                </td>
                <td style={{ padding: '7px 10px', color: '#64748b' }}>
                  {q.url}
                </td>
                <td style={{ padding: '7px 10px', fontSize: 11, color: '#64748b' }}>
                  OFFLINE_QUEUE
                </td>
                <td style={{ padding: '7px 14px', textAlign: 'right' }}>
                  <Link to="/queue" style={{ color: '#0b5cab', fontSize: 12, textDecoration: 'none' }}>
                    Inspect queue →
                  </Link>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </section>
  );
}
