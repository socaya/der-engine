import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders } from '../../test/renderWithProviders';
import { WorkflowActivity } from './WorkflowActivity';

beforeEach(() => {
  // The referral fetch bypasses edgeApi; stub so it doesn't flake.
  vi.spyOn(globalThis, 'fetch' as never).mockImplementation(
    async () => new Response(JSON.stringify({ rows: [] }),
      { status: 200, headers: { 'Content-Type': 'application/json' } }));
});
afterEach(() => vi.restoreAllMocks());

const baseApi = () => ({
  listWorkflows: vi.fn().mockResolvedValue({ workflows: [] }),
  workflowQueue: vi.fn().mockResolvedValue({
    rows: [], appliedDeviceId: null, deviceScopeSource: 'NONE',
  }),
  listPendingApprovals: vi.fn().mockResolvedValue({ rows: [] }),
});

describe('WorkflowActivity', () => {
  it('loading state before resolve', () => {
    const api = baseApi();
    renderWithProviders(<WorkflowActivity api={api as never} />);
    expect(screen.getByTestId('wf-activity-loading')).toBeInTheDocument();
  });

  it('renders empty state and status bar when all empty', async () => {
    const api = baseApi();
    renderWithProviders(<WorkflowActivity api={api as never} />);
    await waitFor(() => expect(screen.getByTestId('wf-activity-recent'))
      .toBeInTheDocument());
    expect(screen.getByTestId('wf-activity-root')).toHaveTextContent('All clear');
    expect(screen.getByText(/No workflows defined/i)).toBeInTheDocument();
  });

  it('renders templates rows and queue counts across tabs', async () => {
    const api = {
      ...baseApi(),
      listWorkflows: vi.fn().mockResolvedValue({
        workflows: [
          { workflowId: 'wf-1', displayName: 'ANC',
            boundMetadataKind: 'PROGRAM', enabled: true,
            steps: [{ ordinal: 0, displayName: 'reg', ownerRole: 'OPERATOR',
                      stepKind: 'CAPTURE', fields: [] }],
            dependencies: [], updatedAt: '2026-11-01T12:00:00Z',
            version: 1, boundMetadataId: 'p1' } as never,
          { workflowId: 'wf-2', displayName: 'IPV',
            boundMetadataKind: 'DATA_SET', enabled: false,
            steps: [], dependencies: [], updatedAt: '2026-11-01T13:00:00Z',
            version: 1, boundMetadataId: 'ds1' } as never,
        ],
      }),
      workflowQueue: vi.fn().mockResolvedValue({
        rows: [
          { runId: 'run-1', businessKey: 'BK-1', workflowId: 'wf-1', workflowName: 'ANC',
            stepName: 'Triage', readiness: 'READY', runUpdatedAt: '2026-11-01T14:00:00Z' },
          { runId: 'run-1', businessKey: 'BK-1', workflowId: 'wf-1', workflowName: 'ANC',
            stepName: 'Lab', readiness: 'READY', runUpdatedAt: '2026-11-01T14:00:00Z' },
          { runId: 'run-2', businessKey: 'BK-2', workflowId: 'wf-2', workflowName: 'IPV',
            stepName: 'Review', readiness: 'BLOCKED', runUpdatedAt: '2026-11-01T13:00:00Z' },
        ] as never[], appliedDeviceId: null, deviceScopeSource: 'NONE',
      }),
      listPendingApprovals: vi.fn().mockResolvedValue({ rows: [{ id: 'a' }] }),
    };
    renderWithProviders(<WorkflowActivity api={api as never} />);
    await waitFor(() => expect(screen.getByTestId('wf-activity-row-wf-1'))
      .toBeInTheDocument());
    expect(screen.getByTestId('wf-activity-row-wf-2')).toBeInTheDocument();
    expect(screen.getByTestId('wf-activity-root')).toHaveTextContent(/need[s]? attention/);

    // Single-focus tabs: switch to Active runs, Queues, and Tools.
    await userEvent.click(screen.getByTestId('wf-tab-runs'));
    expect(screen.getByTestId('wf-activity-active-runs')).toHaveTextContent('BK-1');
    expect(screen.getByTestId('wf-activity-active-runs')).toHaveTextContent('BK-2');

    await userEvent.click(screen.getByTestId('wf-tab-queues'));
    expect(screen.getByTestId('wf-activity-queues')).toHaveTextContent('Approvals pending');

    await userEvent.click(screen.getByTestId('wf-tab-tools'));
    expect(screen.getByTestId('wf-activity-tools')).toHaveTextContent('Peer exchange');
  });

  it('refresh button re-invokes the api', async () => {
    const api = baseApi();
    renderWithProviders(<WorkflowActivity api={api as never} />);
    await waitFor(() => expect(screen.getByTestId('wf-activity-refresh'))
      .toBeInTheDocument());
    const before = api.listWorkflows.mock.calls.length;
    await userEvent.click(screen.getByTestId('wf-activity-refresh'));
    await waitFor(() => expect(api.listWorkflows.mock.calls.length)
      .toBeGreaterThan(before));
  });

  it('queue-ready tone shows "ready to capture"', async () => {
    const api = {
      ...baseApi(),
      workflowQueue: vi.fn().mockResolvedValue({
        rows: [{ runId: 'r1', businessKey: 'BK-1', workflowId: 'w1', workflowName: 'WF',
          stepName: 'S1', readiness: 'READY', runUpdatedAt: '2026-11-01T12:00:00Z' }] as never[],
        appliedDeviceId: null, deviceScopeSource: 'NONE',
      }),
    };
    renderWithProviders(<WorkflowActivity api={api as never} />);
    await waitFor(() => expect(screen.getByTestId('wf-activity-kpi-row'))
      .toBeInTheDocument());
    expect(screen.getByTestId('wf-activity-root'))
      .toHaveTextContent(/ready to capture/);
  });

  it('queue-blocked only tone shows blocked label', async () => {
    const api = {
      ...baseApi(),
      workflowQueue: vi.fn().mockResolvedValue({
        rows: [{ runId: 'r1', businessKey: 'BK-1', workflowId: 'w1', workflowName: 'WF',
          stepName: 'S1', readiness: 'BLOCKED', runUpdatedAt: '2026-11-01T12:00:00Z' }] as never[],
        appliedDeviceId: null, deviceScopeSource: 'NONE',
      }),
    };
    renderWithProviders(<WorkflowActivity api={api as never} />);
    await waitFor(() => expect(screen.getByTestId('wf-activity-kpi-row'))
      .toBeInTheDocument());
    expect(screen.getByTestId('wf-activity-root'))
      .toHaveTextContent(/1 blocked/);
  });

  it('listWorkflows rejection is swallowed — component stays on the empty state', async () => {
    const api = {
      ...baseApi(),
      listWorkflows: vi.fn().mockRejectedValue(new Error('load fail')),
    };
    renderWithProviders(<WorkflowActivity api={api as never} />);
    await waitFor(() =>
      expect(screen.getByTestId('wf-activity-recent'))
        .toBeInTheDocument());
    expect(screen.queryByTestId('wf-activity-error')).toBeNull();
  });

  it('row with null updatedAt renders em-dash fallback', async () => {
    const api = {
      ...baseApi(),
      listWorkflows: vi.fn().mockResolvedValue({
        workflows: [
          { workflowId: 'wf-null', displayName: 'No-timestamp',
            boundMetadataKind: 'PROGRAM', enabled: true,
            steps: [], dependencies: [],
            updatedAt: null,
            version: 1, boundMetadataId: 'p1' } as never,
        ],
      }),
    };
    renderWithProviders(<WorkflowActivity api={api as never} />);
    await waitFor(() =>
      expect(screen.getByTestId('wf-activity-row-wf-null'))
        .toBeInTheDocument());
    expect(screen.getByText('—')).toBeInTheDocument();
  });

  it('workflow with absent steps count defaults to 0', async () => {
    const api = {
      ...baseApi(),
      listWorkflows: vi.fn().mockResolvedValue({
        workflows: [
          { workflowId: 'wf-nostep', displayName: 'No steps',
            boundMetadataKind: 'PROGRAM', enabled: true,
            dependencies: [], updatedAt: '2026-11-03T12:00:00Z',
            version: 1, boundMetadataId: 'p1' } as never,
        ],
      }),
    };
    renderWithProviders(<WorkflowActivity api={api as never} />);
    await waitFor(() =>
      expect(screen.getByTestId('wf-activity-row-wf-nostep'))
        .toBeInTheDocument());
    expect(screen.getByTestId('wf-activity-row-wf-nostep')).toHaveTextContent('0');
  });

  it('lists templates sorted newest-first', async () => {
    const api = {
      ...baseApi(),
      listWorkflows: vi.fn().mockResolvedValue({
        workflows: [
          { workflowId: 'wf-old', displayName: 'Old WF',
            boundMetadataKind: 'PROGRAM', enabled: true,
            steps: [], dependencies: [],
            updatedAt: '2026-11-01T12:00:00Z',
            version: 1, boundMetadataId: 'p-1' } as never,
          { workflowId: 'wf-new', displayName: 'New WF',
            boundMetadataKind: 'DATA_SET', enabled: true,
            steps: [], dependencies: [],
            updatedAt: '2026-11-10T12:00:00Z',
            version: 1, boundMetadataId: 'ds-1' } as never,
        ],
      }),
    };
    renderWithProviders(<WorkflowActivity api={api as never} />);
    await waitFor(() =>
      expect(screen.getByTestId('wf-activity-row-wf-new'))
        .toBeInTheDocument());
    const rows = screen.getAllByRole('row');
    expect(rows[1]).toHaveTextContent('New WF');
    expect(rows[2]).toHaveTextContent('Old WF');
  });
});
