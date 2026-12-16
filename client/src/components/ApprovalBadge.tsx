import { JSX } from 'react';
import { Tag } from '@dhis2/ui';
import type { DeviceStatus } from '../api/edgeApi';

/** Minimal structural shape for devices across the client — matches
 *  both EnrolledDevice (device enrolment) and whatever shape peer
 *  pickers lift for their own device rows. Keeping it structural
 *  means this helper file doesn't force a single device-interface
 *  choice on callers. */
interface DeviceOptionShape {
  readonly deviceId: string;
  readonly displayName?: string | null;
  readonly status: DeviceStatus;
}

interface ApprovalBadgeProps {
  readonly status: DeviceStatus;
  readonly compact?: boolean;
  readonly title?: string;
}

const LABEL: Record<DeviceStatus, string> = {
  APPROVED: 'Approved',
  PENDING: 'Pending approval',
  SUSPENDED: 'Suspended',
  REVOKED: 'Revoked',
};

/** Client-side mirror of admin-ui's ApprovalBadge. Renders the
 *  device approval state using the @dhis2/ui Tag primitive so it fits
 *  naturally in the DHIS2-styled client surfaces (SessionDetails,
 *  DeviceBoot banner, CaptureFormRenderer banner).
 *
 *  Prop parity with the admin-ui component: `status` drives tone,
 *  `title` overrides the tooltip, `compact` toggles the smaller
 *  variant for table cells. */
export function ApprovalBadge(
  { status, compact, title }: ApprovalBadgeProps,
): JSX.Element {
  const tone = TONE[status];
  const tagProps: Record<string, unknown> = { [tone]: true };
  if (compact) tagProps.compact = true;
  /* @dhis2/ui Tag doesn't forward arbitrary DOM attributes, so wrap
   *  in a span so title + data-test land on something testable. */
  return (
    <span
      data-test={`approval-badge-${status.toLowerCase()}`}
      title={title ?? LABEL[status]}
      style={{ display: 'inline-flex' }}>
      <Tag {...tagProps}>{LABEL[status]}</Tag>
    </span>
  );
}

/* Tag colour variants in @dhis2/ui: positive | neutral | negative. */
const TONE: Record<DeviceStatus, 'positive' | 'neutral' | 'negative'> = {
  APPROVED: 'positive',
  PENDING: 'neutral',
  SUSPENDED: 'neutral',
  REVOKED: 'negative',
};

/** Mirrors admin-ui/components/ApprovalBadge.canOwnWorkflowStep —
 *  a single source of truth for the "approved devices only" invariant
 *  that lives server-side in CaptureWorkflowService.save. */
export function canOwnWorkflowStep(status: DeviceStatus): boolean {
  return status === 'APPROVED';
}

/** `<option>` / picker label for a device — approved devices show
 *  just their name, everything else gets a "— <state>" suffix so an
 *  operator can see at a glance why a device is unselectable. */
export function deviceOptionLabel(d: DeviceOptionShape): string {
  const name = d.displayName ?? d.deviceId.slice(0, 12);
  return d.status === 'APPROVED' ? name : `${name} — ${LABEL[d.status]}`;
}
