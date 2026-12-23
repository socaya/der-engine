import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import {
  ApprovalBadge,
  canOwnWorkflowStep,
  deviceOptionLabel,
} from './ApprovalBadge';
import type { DeviceStatus } from '../api/edgeApi';

describe('ApprovalBadge', () => {
  it('renders each of the four device statuses with the expected label', () => {
    const cases: Array<{ status: DeviceStatus; label: string }> = [
      { status: 'APPROVED',  label: 'Approved' },
      { status: 'PENDING',   label: 'Pending approval' },
      { status: 'SUSPENDED', label: 'Suspended' },
      { status: 'REVOKED',   label: 'Revoked' },
    ];
    for (const { status, label } of cases) {
      const { unmount } = render(<ApprovalBadge status={status} />);
      const badge = screen.getByTestId(`approval-badge-${status.toLowerCase()}`);
      expect(badge).toHaveTextContent(label);
      unmount();
    }
  });

  it('defaults the tooltip to the long label and respects a custom one', () => {
    const { unmount } = render(<ApprovalBadge status="PENDING" />);
    expect(screen.getByTestId('approval-badge-pending').getAttribute('title'))
      .toBe('Pending approval');
    unmount();
    render(<ApprovalBadge status="REVOKED" title="This device cannot own steps" />);
    expect(screen.getByTestId('approval-badge-revoked').getAttribute('title'))
      .toBe('This device cannot own steps');
  });
});

describe('canOwnWorkflowStep', () => {
  it('is true only for APPROVED', () => {
    expect(canOwnWorkflowStep('APPROVED')).toBe(true);
    expect(canOwnWorkflowStep('PENDING')).toBe(false);
    expect(canOwnWorkflowStep('SUSPENDED')).toBe(false);
    expect(canOwnWorkflowStep('REVOKED')).toBe(false);
  });
});

describe('deviceOptionLabel', () => {
  it('returns just the name for APPROVED devices', () => {
    expect(deviceOptionLabel({
      deviceId: 'dev-1', displayName: 'Kiosk A', status: 'APPROVED',
    } as never)).toBe('Kiosk A');
  });

  it('appends the label for non-APPROVED devices', () => {
    expect(deviceOptionLabel({
      deviceId: 'dev-2', displayName: 'Kiosk B', status: 'PENDING',
    } as never)).toBe('Kiosk B — Pending approval');
    expect(deviceOptionLabel({
      deviceId: 'dev-3', displayName: 'Kiosk C', status: 'REVOKED',
    } as never)).toBe('Kiosk C — Revoked');
  });

  it('falls back to a short deviceId when displayName is missing', () => {
    expect(deviceOptionLabel({
      deviceId: 'abcdefghij1234', displayName: null, status: 'APPROVED',
    } as never)).toBe('abcdefghij12');
  });
});
