import type { ReactNode } from 'react';
import { createContext, useCallback, useContext, useEffect, useMemo, useState } from 'react';
import * as edgeApi from '../api/edgeApi';
import type { SignInResponse } from '../api/edgeApi';
import {
  clearSessionFromVault,
  readSessionFromVault,
  saveSessionToVault,
} from '../offline/vault';

/**
 * DER session context. The DER_SESSION cookie is HTTP-only, so the client
 * cannot read it directly — this context tracks whether the server-side
 * session is live by probing GET /edge-api/v1/auth/session.
 *
 * Offline continuity: on every successful session probe or sign-in, the
 * non-sensitive session identity (userId, username, displayName, roles,
 * expiresAt) is persisted in localStorage. If the user reloads the PWA
 * while DER Server is OFF (`EDGE_UNREACHABLE`), a non-expired cached
 * session keeps the operator in their local workspace (`offline: true`)
 * so offline capture and peer-to-peer workflow handoffs continue without
 * interruption. Explicit sign-out or a 401 response clears the cache.
 */

const CACHED_SESSION_KEY = 'der.client.cachedSession.v1';

function readCachedSession(): SignInResponse | null {
  try {
    const raw = globalThis.localStorage?.getItem(CACHED_SESSION_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as Partial<SignInResponse>;
    if (!parsed || typeof parsed.userId !== 'string' || typeof parsed.username !== 'string') {
      return null;
    }
    if (parsed.expiresAt) {
      const exp = Date.parse(parsed.expiresAt);
      if (Number.isFinite(exp) && exp < Date.now()) {
        globalThis.localStorage?.removeItem(CACHED_SESSION_KEY);
        return null;
      }
    }
    return parsed as SignInResponse;
  } catch {
    return null;
  }
}

function writeCachedSession(user: SignInResponse): void {
  try {
    globalThis.localStorage?.setItem(CACHED_SESSION_KEY, JSON.stringify(user));
  } catch {
    // Storage unavailable / quota exceeded — non-fatal.
  }
  void saveSessionToVault({
    userId: user.userId,
    username: user.username,
    ...(user.displayName ? { displayName: user.displayName } : {}),
    roles: user.roles ?? [],
    ...(user.expiresAt ? { expiresAt: user.expiresAt } : {}),
  }).catch(() => undefined);
}

function clearCachedSession(): void {
  try {
    globalThis.localStorage?.removeItem(CACHED_SESSION_KEY);
  } catch {
    // Ignore storage errors.
  }
  void clearSessionFromVault().catch(() => undefined);
}

export type AuthState =
  | { status: 'INITIAL' }
  | { status: 'ANONYMOUS' }
  | { status: 'AUTHENTICATED'; user: SignInResponse; offline?: boolean }
  | { status: 'EDGE_DOWN' };

interface AuthContextValue {
  state: AuthState;
  signIn: (username: string, password: string) => Promise<void>;
  signOut: () => Promise<void>;
  refresh: () => Promise<void>;
}

const AuthContext = createContext<AuthContextValue | null>(null);

export interface AuthProviderProps {
  readonly children: ReactNode;
  /** Only for tests — allows injecting a fake set of edgeApi fns. */
  readonly api?: Pick<typeof edgeApi, 'session' | 'signIn' | 'signOut'>;
}

export function AuthProvider({ children, api = edgeApi }: AuthProviderProps): JSX.Element {
  const [state, setState] = useState<AuthState>({ status: 'INITIAL' });

  const refresh = useCallback(async (): Promise<void> => {
    try {
      const user = await api.session();
      writeCachedSession(user);
      void import('../p2p/peerAuth').then((m) => m.refreshPeerAttestation()).catch(() => undefined);
      setState({ status: 'AUTHENTICATED', user, offline: false });
    } catch (err) {
      if (err instanceof edgeApi.EdgeApiError && err.code === 'EDGE_UNREACHABLE') {
        const vaultSession = await readSessionFromVault().catch(() => null);
        const cached = (vaultSession as SignInResponse | null) ?? readCachedSession();
        if (cached) {
          setState({ status: 'AUTHENTICATED', user: cached, offline: true });
          return;
        }
        setState({ status: 'EDGE_DOWN' });
        return;
      }
      clearCachedSession();
      setState({ status: 'ANONYMOUS' });
    }
  }, [api]);

  const doSignIn = useCallback(
    async (username: string, password: string): Promise<void> => {
      const user = await api.signIn(username, password);
      writeCachedSession(user);
      void import('../p2p/peerAuth').then((m) => m.refreshPeerAttestation()).catch(() => undefined);
      setState({ status: 'AUTHENTICATED', user, offline: false });
    },
    [api],
  );

  const doSignOut = useCallback(async (): Promise<void> => {
    clearCachedSession();
    try {
      await api.signOut();
    } finally {
      setState({ status: 'ANONYMOUS' });
    }
  }, [api]);

  useEffect(() => {
    void refresh();
  }, [refresh]);

  const value = useMemo<AuthContextValue>(
    () => ({ state, signIn: doSignIn, signOut: doSignOut, refresh }),
    [state, doSignIn, doSignOut, refresh],
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) {
    throw new Error('useAuth must be called inside <AuthProvider>');
  }
  return ctx;
}
