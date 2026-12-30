import { Navigate, Route, Routes, useLocation } from 'react-router-dom';
import { AuthProvider } from './auth/AuthContext';
import { DeviceBoot } from './device/DeviceBoot';
import { RequireAuth } from './components/RequireAuth';
import { SignIn } from './screens/SignIn';
import { DerHome } from './screens/DerHome';
import { SessionDetails } from './screens/SessionDetails';
import { DevicePeers } from './screens/DevicePeers';
import { RecentWork } from './screens/RecentWork';
import { RecentWorkDetail } from './screens/RecentWorkDetail';
import { EdgeConnectionError } from './screens/EdgeConnectionError';
import { OrgUnitBindingProvider } from './orgunit/OrgUnitBindingContext';
import { DerShell } from './shell/DerShell';
import { AggregateDatasetPicker } from './screens/AggregateDatasetPicker';
import { ProgramPicker } from './screens/ProgramPicker';
import { ScheduledEvents } from './screens/ScheduledEvents';
import { SubmittedReview } from './screens/SubmittedReview';
import { Drafts } from './screens/Drafts';
import { Dhis2Status } from './screens/Dhis2Status';
import { SyncStatus } from './screens/SyncStatus';
import { NetworkStatus } from './screens/NetworkStatus';
import { OfflineQueue } from './screens/OfflineQueue';
import { DerStorage } from './screens/DerStorage';
import { HandoverQueue } from './screens/HandoverQueue';
import { AppDispatcher } from './apps/AppDispatcher';
import { ChangePassword } from './screens/ChangePassword';
import { AccountPreferences } from './screens/AccountPreferences';
import { Help } from './screens/Help';
import { AboutDer } from './screens/AboutDer';

/**
 * DER device-client router. The device client is a capture + view
 * surface — metadata management lives in admin-ui. Metadata on the
 * client is consumed only as:
 *   - form fields (D-CAP-3 envelope projection)
 *   - filter options in capture + review screens
 *   - validation inputs: program rules (PRs) and validation rules
 *     (VRs), option sets, min/max, compulsory flags
 * There are no standalone metadata-browsing routes.
 */
export default function App(): JSX.Element {
  return (
    <AuthProvider>
      <OrgUnitBindingProvider>
      <DeviceBoot />
      <Routes>
        {/* Full-viewport routes — no shell chrome. */}
        <Route path="/sign-in" element={<SignIn />} />
        <Route path="/edge-error" element={<EdgeConnectionError />} />
        {/* Everything else runs inside the DerShell. */}
        <Route path="/*" element={<DerShell><InnerRoutes /></DerShell>} />
      </Routes>
      </OrgUnitBindingProvider>
    </AuthProvider>
  );
}

/** Redirect helper that preserves the current URL's search string so
 *  legacy /aggregate/entry?dataSet=X deep-links don't lose their
 *  query params when hopping to the /apps/<appKey> deep-link app.
 *  Route-level :params are not forwarded — the destination app owns
 *  its own path shape — but ?query= carries through. */
function ForwardToApp({ to }: { to: string }): JSX.Element {
  const { search } = useLocation();
  return <Navigate to={`${to}${search}`} replace />;
}

function InnerRoutes(): JSX.Element {
  return (
        <Routes>
          <Route
            path="/"
            element={
              <RequireAuth>
                <DerHome />
              </RequireAuth>
            }
          />
          <Route
            path="/session"
            element={
              <RequireAuth>
                <SessionDetails />
              </RequireAuth>
            }
          />
          <Route
            path="/session/preferences"
            element={
              <RequireAuth>
                <AccountPreferences />
              </RequireAuth>
            }
          />
          <Route
            path="/session/password"
            element={
              <RequireAuth>
                <ChangePassword />
              </RequireAuth>
            }
          />
          <Route
            path="/help"
            element={
              <RequireAuth>
                <Help />
              </RequireAuth>
            }
          />
          <Route
            path="/help/about"
            element={
              <RequireAuth>
                <AboutDer />
              </RequireAuth>
            }
          />
          <Route
            path="/peers"
            element={
              <RequireAuth>
                <DevicePeers />
              </RequireAuth>
            }
          />
          <Route
            path="/recent"
            element={
              <RequireAuth>
                <RecentWork />
              </RequireAuth>
            }
          />
          <Route
            path="/recent/:id"
            element={
              <RequireAuth>
                <RecentWorkDetail />
              </RequireAuth>
            }
          />
          {/* Phase 06 / C-UI-5e — the capture screens migrate to
              DER-dispatched apps. Shell routes redirect for one
              release so existing bookmarks + tests continue to
              work; AppHost shows a clear "install from admin"
              message when the app isn't yet in the catalogue. */}
          <Route path="/aggregate/datasets" element={
            <RequireAuth><AggregateDatasetPicker /></RequireAuth>
          } />
          <Route path="/aggregate/entry"
                 element={<ForwardToApp to="/apps/data-entry" />} />
          <Route path="/programs" element={
            <RequireAuth><ProgramPicker /></RequireAuth>
          } />
          <Route path="/programs/:program/events"
                 element={<ForwardToApp to="/apps/capture" />} />
          <Route path="/programs/:program/events/new"
                 element={<ForwardToApp to="/apps/capture" />} />
          <Route path="/tracker/:program/search"
                 element={<ForwardToApp to="/apps/capture" />} />
          <Route path="/tracker/:program/tei/:tei"
                 element={<ForwardToApp to="/apps/capture" />} />
          <Route path="/tracker/:program/enroll"
                 element={<ForwardToApp to="/apps/capture" />} />
          <Route path="/tracker/:program/stage/:stage/new"
                 element={<ForwardToApp to="/apps/capture" />} />
          <Route path="/scheduled" element={
            <RequireAuth><ScheduledEvents /></RequireAuth>
          } />
          <Route path="/review" element={
            <RequireAuth><SubmittedReview /></RequireAuth>
          } />
          <Route path="/drafts" element={
            <RequireAuth><Drafts /></RequireAuth>
          } />
          {/* Policy-driven Handover Queue (replaces standalone workflow-capture app) */}
          <Route path="/handovers" element={
            <RequireAuth><HandoverQueue /></RequireAuth>
          } />
          <Route path="/workflows"
                 element={<ForwardToApp to="/handovers" />} />
          <Route path="/workflows/*"
                 element={<ForwardToApp to="/handovers" />} />
          <Route path="/apps/workflow-capture"
                 element={<ForwardToApp to="/handovers" />} />
          <Route path="/capture/runs"
                 element={<ForwardToApp to="/handovers" />} />
          <Route path="/capture/runs/:id/form"
                 element={<ForwardToApp to="/handovers" />} />
          {/* Server-Module status surfaces */}
          <Route path="/dhis2/status" element={
            <RequireAuth><Dhis2Status /></RequireAuth>
          } />
          <Route path="/sync/status" element={
            <RequireAuth><SyncStatus /></RequireAuth>
          } />
          <Route path="/network/status" element={
            <RequireAuth><NetworkStatus /></RequireAuth>
          } />
          <Route path="/queue" element={
            <RequireAuth><OfflineQueue /></RequireAuth>
          } />
          <Route path="/storage" element={
            <RequireAuth><DerStorage /></RequireAuth>
          } />
          {/* ADR-0037 C-UI-5b + DER-APPS-DHIS2-001 Phase 2b — one URL
              shape routed through AppDispatcher which picks between the
              DER_ESM host (ESM dynamic import) and the DHIS2_IFRAME host
              (sandboxed iframe) based on the catalogue entry. */}
          <Route path="/apps/:appKey" element={
            <RequireAuth><AppDispatcher /></RequireAuth>
          } />
        </Routes>
  );
}
