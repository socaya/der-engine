import { renderHook, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { useReachability } from './useReachability';
import * as edgeApi from '../api/edgeApi';
import type { HealthResponse } from '../api/edgeApi';

function health(dhis2Integrated: boolean): HealthResponse {
  return {
    service: 'der', status: 'ok', version: '0',
    dhis2Integrated,
    dhis2Reference: { version: '2.44' },
    timestamp: 'n',
  };
}

afterEach(() => {
  vi.restoreAllMocks();
  Object.defineProperty(window.navigator, 'onLine',
    { configurable: true, value: true });
});

describe('useReachability', () => {
  beforeEach(() => {
    Object.defineProperty(window.navigator, 'onLine',
      { configurable: true, value: true });
  });

  it('reports "online" when health responds with dhis2Integrated=true', async () => {
    vi.spyOn(edgeApi, 'health').mockResolvedValue(health(true));
    const { result } = renderHook(() => useReachability(99_999));
    await waitFor(() => expect(result.current).toBe('online'));
  });

  it('reports "central-offline" when health says dhis2Integrated=false', async () => {
    vi.spyOn(edgeApi, 'health').mockResolvedValue(health(false));
    const { result } = renderHook(() => useReachability(99_999));
    await waitFor(() => expect(result.current).toBe('central-offline'));
  });

  it('reports "edge-offline" when health throws', async () => {
    vi.spyOn(edgeApi, 'health').mockRejectedValue(new Error('down'));
    const { result } = renderHook(() => useReachability(99_999));
    await waitFor(() => expect(result.current).toBe('edge-offline'));
  });

  it('reports "browser-offline" when navigator.onLine is false at mount', async () => {
    Object.defineProperty(window.navigator, 'onLine',
      { configurable: true, value: false });
    /* health() must never be called in this branch — assert no probe. */
    const spy = vi.spyOn(edgeApi, 'health').mockResolvedValue(health(true));
    const { result } = renderHook(() => useReachability(99_999));
    await waitFor(() => expect(result.current).toBe('browser-offline'));
    expect(spy).not.toHaveBeenCalled();
  });
});
