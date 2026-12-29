import { fireEvent, screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { NetworkStatus } from './NetworkStatus';
import { renderWithProviders } from '../test/renderWithProviders';

const status = { mode: 'edge-only', wanOnline: true, lanOnline: true };
const ifaces = [
  { name: 'eth0', state: 'up', purpose: 'wan', ipv4: '192.168.1.5', mac: 'aa:bb:cc:dd:ee:ff' },
  { name: 'wlan0', state: 'up', purpose: 'ap', ipv4: '10.0.0.1', mac: '11:22:33:44:55:66' },
];
const ap = { ssid: 'DER-EDGE', band: '5GHz', security: 'WPA2', channel: 36, running: true };

afterEach(() => { vi.restoreAllMocks(); });

function stubApi(overrides: Record<string, unknown> = {}): never {
  return {
    networkStatus: vi.fn().mockResolvedValue(status),
    listNetworkInterfaces: vi.fn().mockResolvedValue({ interfaces: ifaces }),
    networkAccessPoint: vi.fn().mockResolvedValue(ap),
    ...overrides,
  } as never;
}

describe('NetworkStatus', () => {
  it('renders status, AP, and interfaces across focused tabs', async () => {
    renderWithProviders(<NetworkStatus api={stubApi()} />);
    await waitFor(() =>
      expect(screen.getByTestId('network-status-heading')).toBeInTheDocument());
    expect(screen.getByTestId('network-status-mode')).toHaveTextContent('edge-only');

    fireEvent.click(screen.getByTestId('network-tab-ap'));
    expect(screen.getByTestId('network-ap-ssid')).toHaveTextContent('DER-EDGE');

    fireEvent.click(screen.getByTestId('network-tab-interfaces'));
    expect(screen.getByTestId('network-iface-eth0')).toHaveTextContent('192.168.1.5');
    expect(screen.getByTestId('network-iface-wlan0')).toHaveTextContent('ap');
  });

  it('empty state when server returns no interfaces', async () => {
    renderWithProviders(
      <NetworkStatus api={stubApi({
        listNetworkInterfaces: vi.fn().mockResolvedValue({ interfaces: [] }),
      })} />,
    );
    await waitFor(() =>
      expect(screen.getByTestId('network-tab-interfaces')).toBeInTheDocument());
    fireEvent.click(screen.getByTestId('network-tab-interfaces'));
    expect(screen.getByTestId('network-ifaces-empty')).toBeInTheDocument();
  });

  it('empty summary + empty AP when server returns {}', async () => {
    renderWithProviders(
      <NetworkStatus api={stubApi({
        networkStatus: vi.fn().mockResolvedValue({}),
        networkAccessPoint: vi.fn().mockResolvedValue({}),
      })} />,
    );
    await waitFor(() =>
      expect(screen.getByTestId('network-status-empty')).toBeInTheDocument());
    fireEvent.click(screen.getByTestId('network-tab-ap'));
    expect(screen.getByTestId('network-ap-empty')).toBeInTheDocument();
  });

  it('filters out object-valued and null-valued keys from the summary', async () => {
    renderWithProviders(
      <NetworkStatus api={stubApi({
        networkStatus: vi.fn().mockResolvedValue({
          mode: 'edge-only',
          wanOnline: null,
          extras: { nested: 'ignored' },
        }),
      })} />,
    );
    await waitFor(() =>
      expect(screen.getByTestId('network-status-mode')).toBeInTheDocument());
    expect(screen.queryByTestId('network-status-extras')).not.toBeInTheDocument();
    expect(screen.queryByTestId('network-status-wanOnline')).not.toBeInTheDocument();
  });

  it('error state when a fetch rejects', async () => {
    renderWithProviders(
      <NetworkStatus api={stubApi({
        networkStatus: vi.fn().mockRejectedValue(new Error('boom')),
      })} />,
    );
    await waitFor(() =>
      expect(screen.getByTestId('network-status-error')).toBeInTheDocument());
  });

  it('non-Error rejection surfaces as string', async () => {
    renderWithProviders(
      <NetworkStatus api={stubApi({
        networkStatus: vi.fn().mockRejectedValue('nope'),
      })} />,
    );
    await waitFor(() =>
      expect(screen.getByTestId('network-status-error')).toBeInTheDocument());
  });

  it('coerces non-primitive interface fields to —', async () => {
    renderWithProviders(
      <NetworkStatus api={stubApi({
        listNetworkInterfaces: vi.fn().mockResolvedValue({ interfaces: [{
          name: 'eth0', state: null, purpose: undefined, ipv4: {}, mac: 'aa',
        }] }),
      })} />,
    );
    await waitFor(() =>
      expect(screen.getByTestId('network-tab-interfaces')).toBeInTheDocument());
    fireEvent.click(screen.getByTestId('network-tab-interfaces'));
    const cells = screen.getByTestId('network-iface-eth0').querySelectorAll('td');
    expect(cells[1].textContent).toBe('—');
    expect(cells[2].textContent).toBe('—');
    expect(cells[3].textContent).toBe('—');
  });

  it('renders peer edge network nodes and facility mesh devices when present', async () => {
    renderWithProviders(
      <NetworkStatus api={stubApi({
        listNetworkPeers: vi.fn().mockResolvedValue({
          peers: [{
            id: 'peer-1',
            nodeId: 'kampala-hub',
            siteId: 'ug-central',
            endpoint: '10.88.0.1:51820',
            allowedIps: '10.88.0.0/24',
            state: 'CONNECTED',
            trust: 'TRUSTED',
            lastHandshake: '2026-10-22T09:59:00Z',
          }],
        }),
        networkMesh: vi.fn().mockResolvedValue({
          der: { ipAddress: '192.168.50.1', fingerprint: 'sha256:abcd1234' },
          devices: [{
            id: 'dev-1',
            name: 'Ward Tablet 01',
            link: 'wifi',
            ip: '192.168.50.22',
            status: 'online',
            sync: { state: 'synced', pending: 0 },
            lastSeen: '2026-10-22T09:59:30Z',
          }],
          connections: [],
          summary: { devices: 1, devicesOnline: 1, peers: 1, peersConnected: 1 },
        }),
      })} />,
    );
    await waitFor(() =>
      expect(screen.getByTestId('network-tab-peers')).toBeInTheDocument());
    fireEvent.click(screen.getByTestId('network-tab-peers'));
    await waitFor(() =>
      expect(screen.getByTestId('network-peer-peer-1')).toBeInTheDocument());
    expect(screen.getByTestId('network-peer-peer-1')).toHaveTextContent('kampala-hub');
    expect(screen.getByTestId('network-peer-peer-1')).toHaveTextContent('10.88.0.1:51820');

    fireEvent.click(screen.getByTestId('network-tab-devices'));
    expect(screen.getByTestId('network-mesh-device-dev-1')).toHaveTextContent('Ward Tablet 01');
  });
});
