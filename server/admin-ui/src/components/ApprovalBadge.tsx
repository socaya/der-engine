import { JSX } from 'react';
import type { DeviceStatus, EdgeDeviceRow } from '../api/edgeApi';

interface ApprovalBadgeProps {
  status: DeviceStatus;
  size?: 'sm' | 'xs';
  title?: string;
}

const TONE: Record<DeviceStatus, 'success' | 'warning' | 'danger' | 'neutral'> = {
  APPROVED: 'success',
  PENDING: 'warning',
  SUSPENDED: 'warning',
  REVOKED: 'danger',
};

const LABEL: Record<DeviceStatus, string> = {
  APPROVED: 'Approved',
  PENDING: 'Pending approval',
  SUSPENDED: 'Suspended',
  REVOKED: 'Revoked',
};

/** Compact status marker for device approval state. Reused by every
 *  device picker + run-detail banner so operators see the same vocabulary
 *  regardless of where a device is referenced. Uses the shared ea-chip
 *  dot+text pattern (see styles.css). */
export function ApprovalBadge({ status, size, title }: ApprovalBadgeProps): JSX.Element {
  const tone = TONE[status];
  const style = size === 'xs'
    ? { fontSize: '12px' }
    : undefined;
  return (
    <span className={`ea-chip ea-chip--${tone}`}
          data-test={`approval-badge-${status.toLowerCase()}`}
          data-status={status}
          title={title ?? LABEL[status]}
          style={style}>
      {LABEL[status]}
    </span>
  );
}

/** Returns true when a device is allowed to own a workflow step. Mirrors
 *  the server-side invariant that will land in step 4 of the workflow-UI
 *  plan: only APPROVED devices can be assigned. */
export function canOwnWorkflowStep(status: DeviceStatus): boolean {
  return status === 'APPROVED';
}

/** `<option>` label for a device inside a step/queue/handoff picker.
 *  APPROVED devices just show their name; everything else gets a
 *  "— <state>" suffix so the operator can tell at a glance why the
 *  option is disabled. */
export function deviceOptionLabel(d: EdgeDeviceRow): string {
  const name = d.displayName ?? d.deviceId.slice(0, 12);
  return d.status === 'APPROVED' ? name : `${name} — ${LABEL[d.status]}`;
}
