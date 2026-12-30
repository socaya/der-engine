import { fireEvent, screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { Dhis2Status } from './Dhis2Status';
import { renderWithProviders } from '../test/renderWithProviders';
import type { Dhis2DetailsSnapshot } from '../api/edgeApi';

const ping = {
  reachable: true, observedVersion: '2.44', latencyMs: 42,
  probedAt: '2026-11-05T10:00:00Z', message: null,
};
const compat = {
  status: 'COMPATIBLE', observedVersion: '2.44', pinnedVersion: '2.44',
  revision: 'abc', buildTime: '2026-10-01', message: null,
};

const fullDetails: Dhis2DetailsSnapshot = {
  reachability: {
    ...ping,
    gateState: 'ONLINE',
    gateSince: '2026-11-05T09:00:00Z',
    consecutiveSuccess: 12,
    consecutiveFailure: 0,
    drainsAllowed: true,
  },
  instance: {
    systemName: 'Uganda HMIS',
    systemId: 'sys-uid-1',
    version: '2.44-SNAPSHOT',
    revision: 'abc1234',
    buildTime: '2026-10-01T00:00:00Z',
    contextPath: 'https://hmis.health.go.ug/dhis',
    calendar: 'iso8601',
    dateFormat: 'yyyy-MM-dd',
    serverTimeZoneId: 'Africa/Kampala',
    serverTimeZoneDisplayName: 'East Africa Time',
    serverDate: '2026-11-05T10:00:00Z',
    lastAnalyticsTableSuccess: '2026-11-05T03:00:00Z',
    lastAnalyticsTableRuntime: '00:04:12',
    databaseName: 'dhis2',
    spatialSupport: true,
  },
  connection: {
    configuredUrl: 'https://hmis.health.go.ug/dhis',
    authMode: 'PAT',
    serviceAccount: null,
    connectTimeoutMs: 10000,
    proxyEnabled: true,
    proxyAllowWrites: false,
    updatedAt: '2026-11-01T08:00:00Z',
    boundOrgUnit: {
      bound: true,
      orgUnitId: 'ou-mulago',
      displayName: 'Mulago National Referral',
      path: '/ug/kampala/ou-mulago',
    },
  },
  compatibility: {
    ...compat,
    profileName: '2.44',
    minSupportedVersion: '2.41',
    maxTestedVersion: '2.44',
    compatMode: 'strict',
    probeCapturedAt: '2026-11-05T09:30:00Z',
    probeDurationMs: 185,
    endpoints: [
      { endpoint: '/api/system/info', method: 'GET', status: 200, durationMs: 38, reachable: true, notes: 'ok' },
    ],
  },
  metadata: {
    available: true,
    snapshotId: 7,
    importedAt: '2026-11-05T08:00:00Z',
    importedFrom: 'https://hmis.health.go.ug/dhis',
    centralVersion: '2.44-SNAPSHOT',
    centralRevision: 'abc1234',
    fingerprint: 'deadbeef1234',
    counts: {
      organisationUnits: 142,
      dataElements: 510,
      dataSets: 18,
      programs: 9,
      trackedEntityTypes: 3,
    },
  },
  supportedApis: {
    totalEndpoints: 2,
    supportedDhis2Versions: '2.41 – 2.44',
    supportedApiVersions: ['40', '41', '42', '43', '44'],
    domains: ['Analytics & Maps', 'Tracker & Events'],
    endpoints: [
      {
        path: '/api/analytics',
        methods: ['GET'],
        domain: 'Analytics & Maps',
        controller: 'AnalyticsQueryController',
        versioned: true,
      },
      {
        path: '/api/tracker/trackedEntities',
        methods: ['GET', 'POST'],
        domain: 'Tracker & Events',
        controller: 'TrackerListController',
        versioned: true,
      },
    ],
  },
};

afterEach(() => { vi.restoreAllMocks(); });

describe('Dhis2Status', () => {
  it('renders rich Central DHIS2 details across Connection, Instance, Compatibility, and Metadata tabs', async () => {
    const api = {
      dhis2Details: vi.fn().mockResolvedValue(fullDetails),
      dhis2Ping: vi.fn(),
      dhis2Compat: vi.fn(),
    };
    renderWithProviders(<Dhis2Status api={api as never} />);
    await waitFor(() =>
      expect(screen.getByTestId('dhis2-status-heading')).toHaveTextContent('Uganda HMIS'));
    expect(screen.getByTestId('dhis2-ping-ok')).toBeInTheDocument();
    expect(screen.getByTestId('dhis2-configured-url')).toHaveTextContent('https://hmis.health.go.ug/dhis');
    expect(screen.getByTestId('dhis2-auth-mode')).toHaveTextContent('PAT');
    expect(screen.getByTestId('dhis2-bound-ou')).toHaveTextContent('Mulago National Referral');

    fireEvent.click(screen.getByTestId('dhis2-tab-instance'));
    expect(screen.getByTestId('dhis2-system-name')).toHaveTextContent('Uganda HMIS');
    expect(screen.getByTestId('dhis2-system-id')).toHaveTextContent('sys-uid-1');
    expect(screen.getByTestId('dhis2-calendar')).toHaveTextContent('iso8601');
    expect(screen.getByTestId('dhis2-timezone')).toHaveTextContent('Africa/Kampala');
    expect(screen.getByTestId('dhis2-database')).toHaveTextContent('dhis2');

    fireEvent.click(screen.getByTestId('dhis2-tab-compat'));
    expect(screen.getByTestId('dhis2-compat-status')).toHaveTextContent('COMPATIBLE');
    expect(screen.getByText('/api/system/info')).toBeInTheDocument();

    fireEvent.click(screen.getByTestId('dhis2-tab-metadata'));
    expect(screen.getByTestId('dhis2-metadata-snapshot')).toHaveTextContent('#7');
    expect(screen.getByTestId('dhis2-meta-ous')).toHaveTextContent('142');

    fireEvent.click(screen.getByTestId('dhis2-tab-apis'));
    expect(screen.getByTestId('dhis2-apis-count')).toHaveTextContent('2 across 2 domains');
    expect(screen.getByText('/api/analytics')).toBeInTheDocument();
    expect(screen.getByText('/api/tracker/trackedEntities')).toBeInTheDocument();

    fireEvent.change(screen.getByTestId('dhis2-apis-search'), { target: { value: 'tracker' } });
    expect(screen.getByTestId('dhis2-apis-shown')).toHaveTextContent('Showing 1 of 2');
    expect(screen.queryByText('/api/analytics')).not.toBeInTheDocument();
  });

  it('falls back cleanly to ping + compat when dhis2Details is absent', async () => {
    const api = {
      dhis2Ping: vi.fn().mockResolvedValue(ping),
      dhis2Compat: vi.fn().mockResolvedValue(compat),
    };
    renderWithProviders(<Dhis2Status api={api as never} />);
    await waitFor(() =>
      expect(screen.getByTestId('dhis2-status-heading')).toBeInTheDocument());
    expect(screen.getByTestId('dhis2-ping-ok')).toBeInTheDocument();
    expect(screen.getByTestId('dhis2-ping-version')).toHaveTextContent('2.44');
    expect(screen.getByTestId('dhis2-ping-latency')).toHaveTextContent('42');

    fireEvent.click(screen.getByTestId('dhis2-tab-compat'));
    expect(screen.getByTestId('dhis2-compat-status')).toHaveTextContent('COMPATIBLE');
  });

  it('shows Unreachable when ping.reachable=false', async () => {
    const api = {
      dhis2Ping: vi.fn().mockResolvedValue({
        ...ping, reachable: false, message: 'timeout',
      }),
      dhis2Compat: vi.fn().mockResolvedValue({ ...compat, status: 'DEGRADED' }),
    };
    renderWithProviders(<Dhis2Status api={api as never} />);
    await waitFor(() =>
      expect(screen.getByTestId('dhis2-ping-fail')).toBeInTheDocument());
    expect(screen.getByTestId('dhis2-ping-message')).toHaveTextContent('timeout');
    fireEvent.click(screen.getByTestId('dhis2-tab-compat'));
    expect(screen.getByTestId('dhis2-compat-status')).toHaveTextContent('DEGRADED');
  });

  it('shows diagnostic message for incompatible status', async () => {
    const api = {
      dhis2Ping: vi.fn().mockResolvedValue(ping),
      dhis2Compat: vi.fn().mockResolvedValue({ ...compat, status: 'INCOMPATIBLE', message: 'bad' }),
    };
    renderWithProviders(<Dhis2Status api={api as never} />);
    await waitFor(() =>
      expect(screen.getByTestId('dhis2-tab-compat')).toBeInTheDocument());
    fireEvent.click(screen.getByTestId('dhis2-tab-compat'));
    expect(screen.getByTestId('dhis2-compat-message')).toHaveTextContent('bad');
  });

  it('error state when the fetch rejects', async () => {
    const api = {
      dhis2Ping: vi.fn().mockRejectedValue(new Error('boom')),
      dhis2Compat: vi.fn().mockResolvedValue(compat),
    };
    renderWithProviders(<Dhis2Status api={api as never} />);
    await waitFor(() =>
      expect(screen.getByTestId('dhis2-status-error')).toBeInTheDocument());
  });

  it('treats typical WAN latency (491 ms) as Normal rather than High latency', async () => {
    const api = {
      dhis2Ping: vi.fn().mockResolvedValue({ ...ping, latencyMs: 491 }),
      dhis2Compat: vi.fn().mockResolvedValue(compat),
    };
    renderWithProviders(<Dhis2Status api={api as never} />);
    await waitFor(() =>
      expect(screen.getByTestId('dhis2-ping-latency')).toHaveTextContent('491 ms'));
    expect(screen.getByTestId('dhis2-ping-latency')).toHaveTextContent('Normal');
    expect(screen.getByTestId('dhis2-ping-latency')).not.toHaveTextContent('High latency');
  });

  it('non-Error rejection surfaces as string', async () => {
    const api = {
      dhis2Ping: vi.fn().mockRejectedValue('nope'),
      dhis2Compat: vi.fn().mockResolvedValue(compat),
    };
    renderWithProviders(<Dhis2Status api={api as never} />);
    await waitFor(() =>
      expect(screen.getByTestId('dhis2-status-error')).toBeInTheDocument());
  });
});
