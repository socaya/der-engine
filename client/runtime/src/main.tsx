import React from 'react';
import { createRoot } from 'react-dom/client';
import { BrowserRouter } from 'react-router-dom';
import { DataProvider } from '@dhis2/app-runtime';
import App from './App';
import { installSdkRuntime } from './apps/sdk-runtime';
import { installDerStorageApi } from './storage';
import { startContributionSubscriber } from './p2p';
import { requestPersistentStorage } from './dbe/storage';
import { startPrefetchLoop } from './dbe/prefetch';
import { captureInstallPrompt } from './dbe/pwaInstall';
import './styles/tokens.css';
import './styles/shell.css';
import './styles/screens.css';
import './styles.css';

/*
 * DER device-client entry point under ADR-0004 (hybrid).
 *
 * DataProvider.baseUrl is "/" so every /api/<v>/* URL the data engine
 * generates is absolute. With baseUrl="" the engine emitted relative
 * paths which the browser resolved against the current route
 * (e.g. /aggregate/entry → /aggregate/api/44/...) and 404'd on sub-
 * pages. apiVersion is 44 to match the pinned DHIS2 reference
 * (ADR-0002); DER's /api/* responses are shape-compatible with 2.44.
 *
 * Note: @dhis2/app-runtime defaults to credentials:'include' on fetch calls,
 * so the DER_SESSION cookie flows through without extra wiring.
 */

// C-UI-5c — register the DER Storage Module API and SDK runtime
// on globalThis before any DER-dispatched app bundle can
// `import '@der/app-sdk'`.
installDerStorageApi();
installSdkRuntime();

// DPP.4 — long-lived SSE subscriber that converts server-side
// contribution-completed events into workflow.run-advance DPP/1
// broadcasts over the active mesh. Fire-and-forget; the subscriber
// reconnects with exponential backoff on error and is a no-op
// when the browser hasn't signed in yet (401s silently reconnect).
startContributionSubscriber();

// ADR-0040 DBE Tier-2 — request persistent-storage grant so a user
// clearing browser cache doesn't silently wipe queued submissions.
// Chrome/Edge auto-grant for PWA-installed origins; Firefox prompts
// the user; Safari grants post-Add-to-Home-Screen. Idempotent +
// cheap; call every boot so a newly-installed PWA upgrades its
// grant automatically on next launch.
requestPersistentStorage().then((granted) => {
  if (granted) {
    console.info('[der] persistent storage granted');
  } else {
    console.warn('[der] persistent storage NOT granted —'
      + ' queued submissions may be evicted. Install the PWA to fix.');
  }
});

// DBE.2b — proactive prefetch loop. Primes the DBE IndexedDB
// mirror with the handful of /api endpoints every DHIS2 app probes
// at boot (me, systemSettings, periodTypes, orgUnits, configuration)
// so DBE.2a's SW interceptor has fresh content when the server
// drops. Idempotent; no-op when offline or the tab is hidden.
startPrefetchLoop();

// ADR-0040 — capture the beforeinstallprompt event (Chrome/Edge only)
// so the DegradedStorageBanner can offer an in-page Install button
// instead of just text instructions. Must register the listener
// before the browser fires it; module-load guarantees that.
captureInstallPrompt();

createRoot(document.getElementById('root')!).render(
  <React.StrictMode>
    <DataProvider baseUrl="/" apiVersion={44}>
      <BrowserRouter>
        <App />
      </BrowserRouter>
    </DataProvider>
  </React.StrictMode>,
);

// §2.3.131 Progressive web app — register the shell-precaching
// service worker on production builds only. Dev (Vite + HMR) is
// skipped so stale cache entries never mask local edits. The SW
// lives at /sw.js with scope '/'; see client/public/sw.js.
if ('serviceWorker' in navigator && import.meta.env.PROD) {
  window.addEventListener('load', () => {
    navigator.serviceWorker.register('/sw.js', { scope: '/' })
      .catch((err) => {
        console.warn('[der] service worker registration failed:', err);
      });
  });
}
