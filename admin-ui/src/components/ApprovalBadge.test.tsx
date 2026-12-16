import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { ApprovalBadge } from './ApprovalBadge';
import type { DeviceStatus } from '../api/edgeApi';

describe('ApprovalBadge', () => {
  it('renders each of the four device statuses with the expected tone', () => {
    const cases: Array<{ status: DeviceStatus; label: string; tone: string }> = [
      { status: 'APPROVED',  label: 'Approved',          tone: 'success' },
      { status: 'PENDING',   label: 'Pending approval',  tone: 'warning' },
      { status: 'SUSPENDED', label: 'Suspended',         tone: 'warning' },
      { status: 'REVOKED',   label: 'Revoked',           tone: 'danger'  },
    ];
    for (const { status, label, tone } of cases) {
      const { unmount } = render(<ApprovalBadge status={status} />);
      const badge = screen.getByTestId(`approval-badge-${status.toLowerCase()}`);
      expect(badge).toHaveTextContent(label);
      expect(badge.className).toContain(`ea-chip--${tone}`);
      expect(badge.getAttribute('data-status')).toBe(status);
      unmount();
    }
  });

  it('defaults title to the long label', () => {
    render(<ApprovalBadge status="PENDING" />);
    expect(screen.getByTestId('approval-badge-pending').getAttribute('title'))
      .toBe('Pending approval');
  });

  it('respects a custom title (used for revoked-owner tooltips)', () => {
    render(<ApprovalBadge status="REVOKED" title="This device cannot own steps" />);
    expect(screen.getByTestId('approval-badge-revoked').getAttribute('title'))
      .toBe('This device cannot own steps');
  });

  it('size="xs" shrinks the font to 12px for dense table rows', () => {
    render(<ApprovalBadge status="APPROVED" size="xs" />);
    const el = screen.getByTestId('approval-badge-approved');
    expect(el.getAttribute('style') ?? '').toContain('font-size: 12px');
  });
});
