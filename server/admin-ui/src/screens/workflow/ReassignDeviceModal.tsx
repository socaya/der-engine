import { JSX, useEffect, useState } from 'react';
import * as edgeApi from '../../api/edgeApi';
import { ApprovalBadge } from '../../components/ApprovalBadge';

interface ReassignDeviceModalProps {
  runId: string;
  workflowId: string;
  currentOwnerDeviceId: string | null;
  onClose: () => void;
  onReassigned: () => void;
}

const BACKDROP: React.CSSProperties = {
  position: 'fixed', inset: 0, background: 'rgba(15, 23, 42, 0.45)',
  display: 'flex', alignItems: 'center', justifyContent: 'center',
  zIndex: 100,
};
const PANEL: React.CSSProperties = {
  background: 'var(--der-surface, #fff)', borderRadius: 'var(--r-md, 8px)',
  boxShadow: '0 20px 48px rgba(15, 23, 42, 0.25)',
  width: 'min(560px, 92vw)', maxHeight: '86vh',
  display: 'flex', flexDirection: 'column',
};
const HEAD: React.CSSProperties = {
  padding: '16px 20px', borderBottom: '1px solid var(--der-rule, #e5e7eb)',
};
const BODY: React.CSSProperties = {
  padding: 20, overflowY: 'auto', flex: 1,
  display: 'flex', flexDirection: 'column', gap: 12,
};
const FOOT: React.CSSProperties = {
  padding: 16, borderTop: '1px solid var(--der-rule, #e5e7eb)',
  display: 'flex', justifyContent: 'flex-end', gap: 8,
};
const CALLOUT_WARN: React.CSSProperties = {
  padding: '10px 12px', borderRadius: 'var(--r-md, 8px)',
  background: 'var(--der-warning-wash, #fef8eb)',
  border: '1px solid var(--der-warning-ink, #8f5708)',
  color: 'var(--der-ink-900)', fontSize: 'var(--fs-sm)',
};
const CALLOUT_DANGER: React.CSSProperties = {
  ...CALLOUT_WARN,
  background: 'var(--der-danger-wash, #fef2f2)',
  border: '1px solid var(--der-danger-ink, #b91c1c)',
};

/** Workflow-UI step 7: inline modal used by the WorkflowRunDetail
 *  "Needs reassignment" banner. Lists devices from
 *  GET /workflows/{id}/eligible-devices (server-vetted — approved
 *  only) and POSTs to /workflows/runs/{runId}/reassign. */
export function ReassignDeviceModal({
  runId, workflowId, currentOwnerDeviceId, onClose, onReassigned,
}: ReassignDeviceModalProps): JSX.Element {
  const [devices, setDevices] = useState<edgeApi.EdgeDeviceRow[] | null>(null);
  const [selected, setSelected] = useState<string>('');
  const [loadError, setLoadError] = useState<string | null>(null);
  const [saveError, setSaveError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    edgeApi.getEligibleDevices(workflowId)
      .then((r) => setDevices(r.devices ?? []))
      .catch((e: unknown) => setLoadError(e instanceof Error ? e.message : String(e)));
  }, [workflowId]);

  async function submit(): Promise<void> {
    if (!selected) return;
    setSaving(true);
    setSaveError(null);
    try {
      await edgeApi.reassignRunOwner(runId, selected);
      onReassigned();
    } catch (err) {
      setSaveError(err instanceof Error ? err.message : String(err));
    } finally {
      setSaving(false);
    }
  }

  return (
    <div style={BACKDROP}
         data-test="reassign-modal-backdrop"
         onClick={onClose}>
      <div style={PANEL}
           data-test="reassign-modal"
           onClick={(e) => e.stopPropagation()}
           role="dialog"
           aria-labelledby="reassign-modal-title">
        <header style={HEAD}>
          <h2 id="reassign-modal-title" style={{ margin: 0, fontSize: 'var(--fs-lg, 16px)' }}>
            Reassign current step
          </h2>
        </header>
        <div style={BODY}>
          <p className="ea-text-muted ea-text-sm" style={{ margin: 0 }}>
            Pick an approved device to own this run's current step. All
            other runs on the same step move with it.
          </p>
          {loadError && (
            <div style={CALLOUT_DANGER}
                 data-test="reassign-modal-load-error">
              {loadError}
            </div>
          )}
          {devices == null && !loadError && (
            <div className="ea-text-muted ea-text-sm"
                 data-test="reassign-modal-loading">
              Loading approved devices…
            </div>
          )}
          {devices != null && devices.length === 0 && (
            <div style={CALLOUT_WARN}
                 data-test="reassign-modal-empty">
              No approved devices available. Approve a device in
              Devices & Peers before reassigning.
            </div>
          )}
          {devices != null && devices.length > 0 && (
            <ul data-test="reassign-modal-device-list"
                style={{ listStyle: 'none', padding: 0, margin: 0 }}>
              {devices.map((d) => {
                const isCurrent = d.deviceId === currentOwnerDeviceId;
                return (
                  <li key={d.deviceId}
                      style={{ padding: '8px 0',
                               borderBottom: '1px solid var(--der-rule, #e5e7eb)' }}>
                    <label style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
                      <input type="radio"
                             name="reassign-device"
                             value={d.deviceId}
                             checked={selected === d.deviceId}
                             disabled={isCurrent}
                             data-test={`reassign-modal-option-${d.deviceId}`}
                             onChange={() => setSelected(d.deviceId)} />
                      <span style={{ flex: 1 }}>
                        {d.displayName ?? d.deviceId.slice(0, 12)}
                        {isCurrent && <span className="ea-text-muted ea-text-xs"
                                             style={{ marginLeft: 8 }}>(current)</span>}
                      </span>
                      <ApprovalBadge status={d.status} size="xs" />
                    </label>
                  </li>
                );
              })}
            </ul>
          )}
          {saveError && (
            <div style={CALLOUT_DANGER}
                 data-test="reassign-modal-save-error">
              {saveError}
            </div>
          )}
        </div>
        <footer style={FOOT}>
          <button type="button"
                  className="ea-btn ea-btn--ghost"
                  data-test="reassign-modal-cancel"
                  onClick={onClose}>Cancel</button>
          <button type="button"
                  className="ea-btn ea-btn--primary"
                  data-test="reassign-modal-submit"
                  disabled={!selected || saving}
                  onClick={() => { void submit(); }}>
            {saving ? 'Reassigning…' : 'Reassign'}
          </button>
        </footer>
      </div>
    </div>
  );
}
