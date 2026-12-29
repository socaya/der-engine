import { fireEvent, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders } from '../test/renderWithProviders';
import { OrgUnitProvider } from '../components/OrgUnitContext';
import { Workspace } from './Workspace';
import * as edgeApi from '../api/edgeApi';

const authApi = {
  session: vi.fn().mockResolvedValue({
    userId: 'u1', username: 'admin', displayName: 'Admin',
    roles: ['ADMIN'], expiresAt: '2027-01-01T00:00:00Z',
  }),
  signIn: vi.fn(),
  signOut: vi.fn(),
};

function stubAll(): void {
  vi.spyOn(edgeApi, 'health').mockResolvedValue({
    service: 'der-server', status: 'UP', version: '2.3.124',
    commit: 'abc', branch: 'main', dirty: false, buildTime: 'now',
    dhis2Integrated: true,
    dhis2Reference: { version: '2.44-SNAPSHOT' },
    timestamp: '2026-11-03T12:00:00Z',
  } as unknown as edgeApi.HealthResponse);
  vi.spyOn(edgeApi, 'systemInfo').mockResolvedValue({
    service: 'der-server', timestamp: 'now',
    runtime: { heapUsedBytes: 1024, heapMaxBytes: 4096, uptimeMillis: 3600_000 },
    database: { configured: true, product: 'PostgreSQL 16', sessionCount: 1 },
    scheduler: { started: true, executingJobs: 0, totalJobs: 10 },
    storage: { totalBytes: 1000, usableBytes: 800, derDataRootBytes: 100, derDbSchemaBytes: 50 },
    build: { version: '2.3.124', commit: 'abc', branch: 'main',
             buildTime: 'now', dirty: false },
    dhis2: { configured: true, centralBaseUrl: 'http://localhost:8080/dhis',
             probeReachable: true, probeHttpStatus: 200,
             probeDurationMs: 42, probeVersion: '2.44-SNAPSHOT' },
    apps: { installed: 0, enabled: 0, items: [] },
  } as unknown as edgeApi.SystemInfo);
  vi.spyOn(edgeApi, 'compat').mockResolvedValue({
    pinnedVersion: '2.44-SNAPSHOT', probeReachable: true,
    snapshotId: 1, capturedAt: 'now', centralVersion: '2.44-SNAPSHOT',
    capabilities: {}, pingHistory: [],
  } as unknown as edgeApi.CompatSnapshot);
  vi.spyOn(edgeApi, 'listJobs').mockResolvedValue([]);
  vi.spyOn(edgeApi, 'listConflicts').mockResolvedValue([]);
  vi.spyOn(edgeApi, 'listDevices').mockResolvedValue({ devices: [] });
  vi.spyOn(edgeApi, 'listWorkflows').mockResolvedValue({ workflows: [] });
  vi.spyOn(edgeApi, 'journalStatsByType').mockResolvedValue({});
  vi.spyOn(edgeApi, 'workerHealth').mockResolvedValue({ enabled: true } as unknown as edgeApi.WorkerHealth);
}

describe('Workspace', () => {
  beforeEach(() => { vi.restoreAllMocks(); });
  afterEach(() => { vi.restoreAllMocks(); });

  it('shows a loading placeholder until the parallel probes resolve', () => {
    vi.spyOn(edgeApi, 'health').mockImplementation(() => new Promise(() => undefined));
    vi.spyOn(edgeApi, 'systemInfo').mockImplementation(() => new Promise(() => undefined));
    vi.spyOn(edgeApi, 'compat').mockImplementation(() => new Promise(() => undefined));
    vi.spyOn(edgeApi, 'listJobs').mockImplementation(() => new Promise(() => undefined));
    vi.spyOn(edgeApi, 'listConflicts').mockImplementation(() => new Promise(() => undefined));
    vi.spyOn(edgeApi, 'listDevices').mockImplementation(() => new Promise(() => undefined));
    vi.spyOn(edgeApi, 'listWorkflows').mockImplementation(() => new Promise(() => undefined));
    renderWithProviders(<Workspace />, { authApi });
    expect(screen.getByTestId('loading')).toBeInTheDocument();
  });

  it('renders the 6 DER KPIs and switches cleanly across Sync activity, Action queue, and Edge health tabs', async () => {
    stubAll();
    renderWithProviders(<Workspace />, { authApi });
    await waitFor(() => expect(screen.queryByTestId('loading')).toBeNull());
    expect(document.body.textContent ?? '').toMatch(/2\.3\.124/);
    expect(screen.getByTestId('status-cell-local-records')).toBeInTheDocument();
    expect(screen.getByTestId('status-cell-sync-delivery')).toBeInTheDocument();
    expect(screen.getByTestId('status-cell-needs-review')).toBeInTheDocument();
    expect(screen.getByTestId('status-cell-central-dhis2')).toHaveTextContent('Online');
    expect(screen.getByTestId('status-cell-devices-workflows')).toBeInTheDocument();
    expect(screen.getByTestId('status-cell-edge-storage')).toHaveTextContent('20% used');

    expect(screen.getByTestId('chart-sync-activity')).toBeInTheDocument();

    fireEvent.click(screen.getByTestId('overview-tab-actions'));
    expect(screen.getByTestId('action-center-empty')).toBeInTheDocument();

    fireEvent.click(screen.getByTestId('overview-tab-health'));
    expect(screen.getByTestId('summary-resources')).toHaveTextContent('PostgreSQL');
    expect(screen.getByTestId('summary-resources')).toHaveTextContent('Central DHIS2');
  });

  it('summarises devices in the KPI grid and Edge health tab', async () => {
    stubAll();
    vi.spyOn(edgeApi, 'listDevices').mockResolvedValue({
      devices: [
        { deviceId: 'dev-ok-xxxxxx', status: 'APPROVED', displayName: 'Clinic kiosk',
          lastSeenAt: '2026-11-03T11:00:00Z', assignedUserId: null,
          enrolmentTokenHash: 'h', enrolledAt: 'now',
          approvedBy: null, approvedAt: null, userAgent: 'ua',
          firmwareVersion: null, formFactor: 'TABLET' },
        { deviceId: 'dev-pending-x', status: 'PENDING', displayName: null,
          lastSeenAt: '2026-11-03T10:00:00Z', assignedUserId: null,
          enrolmentTokenHash: 'h', enrolledAt: 'now',
          approvedBy: null, approvedAt: null, userAgent: 'ua',
          firmwareVersion: null, formFactor: 'TABLET' },
      ],
    } as unknown as { devices: edgeApi.EdgeDeviceRow[] });
    renderWithProviders(<Workspace />, { authApi });
    await waitFor(() =>
      expect(screen.getByTestId('status-cell-devices-workflows')).toHaveTextContent(/1 approved/i));
    expect(screen.getByTestId('status-cell-devices-workflows')).toHaveTextContent(/1 pending approval/i);

    fireEvent.click(screen.getByTestId('overview-tab-actions'));
    expect(screen.getByTestId('action-center')).toHaveTextContent(/awaiting approval/i);
  });

  it('summarises workflows in the KPI grid (active / total)', async () => {
    stubAll();
    vi.spyOn(edgeApi, 'listWorkflows').mockResolvedValue({
      workflows: [
        { workflowId: 'wf-1', displayName: 'Weekly aggregate',
          boundMetadataKind: 'DATA_SET', boundMetadataId: 'ds-1',
          enabled: true, version: 1, createdAt: 'now', updatedAt: 'now',
          createdBy: null, steps: [], dependencies: [],
          requiresApproval: false, defaultDeviceId: null },
        { workflowId: 'wf-2', displayName: 'HIV disabled',
          boundMetadataKind: 'PROGRAM', boundMetadataId: 'p-1',
          enabled: false, version: 1, createdAt: 'now', updatedAt: 'now',
          createdBy: null, steps: [], dependencies: [],
          requiresApproval: false, defaultDeviceId: null },
      ],
    } as unknown as { workflows: edgeApi.CaptureWorkflowSummary[] });
    renderWithProviders(<Workspace />, { authApi });
    await waitFor(() =>
      expect(screen.getByTestId('status-cell-devices-workflows')).toHaveTextContent(/1 \/ 2 active/i));
  });

  it('surfaces conflict counts in the KPI and details in the Action queue tab', async () => {
    stubAll();
    vi.spyOn(edgeApi, 'listConflicts').mockResolvedValue([
      { operationId: 'op-1', entityType: 'AGGREGATE_DATA_VALUE',
        entityRef: 'de1|ou1|2026W44', payloadJson: {},
        state: 'CONFLICT_REVIEW', attemptCount: 1,
        lastError: 'rejected', submittedBy: null,
        createdAt: 'now', updatedAt: 'now' },
    ] as unknown as edgeApi.ConflictRow[]);
    renderWithProviders(<Workspace />, { authApi });
    await waitFor(() => expect(screen.queryByTestId('loading')).toBeNull());
    expect(screen.getByTestId('status-cell-needs-review')).toHaveTextContent(/1 conflict/i);

    fireEvent.click(screen.getByTestId('overview-tab-actions'));
    expect(screen.getByTestId('action-center')).toHaveTextContent('de1|ou1|2026W44');
  });

  it('partial failure — one probe rejects → error strip surfaces the message', async () => {
    stubAll();
    vi.spyOn(edgeApi, 'listConflicts').mockRejectedValue(
      new Error('conflict load failed'));
    renderWithProviders(<Workspace />, { authApi });
    await waitFor(() => expect(screen.queryByTestId('loading')).toBeNull());
    expect(document.body.textContent ?? '').toMatch(/conflict load failed/);
  });

  it('DHIS2 unreachable → KPI reports Offline', async () => {
    stubAll();
    vi.spyOn(edgeApi, 'compat').mockResolvedValue({
      pinnedVersion: '2.44', probeReachable: false,
      snapshotId: 1, capturedAt: 'now', centralVersion: null,
      capabilities: {}, pingHistory: [],
    } as unknown as edgeApi.CompatSnapshot);
    renderWithProviders(<Workspace />, { authApi });
    await waitFor(() => expect(screen.queryByTestId('loading')).toBeNull());
    expect(screen.getByTestId('status-cell-central-dhis2')).toHaveTextContent(/Offline/i);
  });

  it('DER health status "ready" is accepted as live', async () => {
    stubAll();
    vi.spyOn(edgeApi, 'health').mockResolvedValue({
      service: 'der-server', status: 'ready', version: '2.3.124',
      commit: 'abc', branch: 'main', dirty: false, buildTime: 'now',
      dhis2Integrated: true, timestamp: 'now',
    } as unknown as edgeApi.HealthResponse);
    renderWithProviders(<Workspace />, { authApi });
    await waitFor(() => expect(screen.queryByTestId('loading')).toBeNull());
    expect(document.body.textContent ?? '').toMatch(/DER Server/);
  });

  it('DER health status "DEGRADED" surfaces raw label', async () => {
    stubAll();
    vi.spyOn(edgeApi, 'health').mockResolvedValue({
      service: 'der-server', status: 'DEGRADED', version: '2.3.124',
      commit: 'abc', branch: 'main', dirty: false, buildTime: 'now',
      dhis2Integrated: true, timestamp: 'now',
    } as unknown as edgeApi.HealthResponse);
    renderWithProviders(<Workspace />, { authApi });
    await waitFor(() => expect(screen.queryByTestId('loading')).toBeNull());
    expect(document.body.textContent ?? '').toMatch(/DEGRADED/);
  });

  it('db missing product → dbUp false branch + scheduler stopped', async () => {
    stubAll();
    vi.spyOn(edgeApi, 'systemInfo').mockResolvedValue({
      service: 'der-server', timestamp: 'now',
      runtime: { heapUsedBytes: 1024, heapMaxBytes: 4096, uptimeMillis: 3600_000 },
      database: { configured: false, sessionCount: 0 },
      scheduler: { started: false, executingJobs: 0, totalJobs: 0 },
      storage: { totalBytes: 100, usableBytes: 90 },
      build: { version: '2.3.124', commit: 'abc', branch: 'main',
               buildTime: 'now', dirty: false },
      dhis2: { configured: true, probeReachable: true, baseUrl: 'x' },
      apps: { installed: 0, enabled: 0, items: [] },
    } as unknown as edgeApi.SystemInfo);
    renderWithProviders(<Workspace />, { authApi });
    await waitFor(() => expect(screen.queryByTestId('loading')).toBeNull());
  });

  it('populated jobs — reliability KPI reflects 50% mix and renders recent jobs table', async () => {
    stubAll();
    const nowIso = new Date().toISOString();
    vi.spyOn(edgeApi, 'listJobs').mockResolvedValue([
      { runId: 1, jobName: 'metadata-sync', outcome: 'SUCCEEDED',
        startedAt: nowIso, finishedAt: nowIso,
        durationMs: 100, triggeredBy: 'SCHEDULED', detail: '{}' },
      { runId: 2, jobName: 'data-push', outcome: 'FAILED',
        startedAt: nowIso, finishedAt: nowIso,
        durationMs: 100, triggeredBy: 'SCHEDULED', detail: '{}' },
    ] as unknown as edgeApi.JobRun[]);
    renderWithProviders(<Workspace />, { authApi });
    await waitFor(() => expect(screen.queryByTestId('loading')).toBeNull());
    expect(document.body.textContent ?? '').toMatch(/50/);
    expect(screen.getByTestId('overview-recent-jobs')).toHaveTextContent('metadata-sync');
  });

  it('shows the Setup Checklist when the facility is not yet bound', async () => {
    stubAll();
    vi.spyOn(edgeApi, 'getOrgUnitBinding').mockResolvedValue({
      bound: false, orgUnitId: null, orgUnitDisplayName: null,
    } as unknown as edgeApi.OrgUnitBinding);
    renderWithProviders(<OrgUnitProvider><Workspace /></OrgUnitProvider>, { authApi });
    await waitFor(() =>
      expect(screen.getByTestId('setup-checklist')).toBeInTheDocument());
    expect(screen.getByTestId('setup-step-facility')).toBeInTheDocument();
  });
});
