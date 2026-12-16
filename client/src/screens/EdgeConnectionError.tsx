import { useEffect, useState } from 'react';
import { Button, Card, NoticeBox } from '@dhis2/ui';
import { useAuth } from '../auth/AuthContext';

/**
 * DC-18 Edge connection error.
 *
 * Shown when the AuthContext probes GET /edge-api/v1/auth/session and
 * gets EDGE_UNREACHABLE. Clear, actionable copy — the user should
 * check that the DER server is actually up on the edge host rather
 * than guess that it's a network issue.
 *
 * Phase C-UI-7 (der-client cleanup P0.5): auto-retry with exponential
 * backoff so a tablet running the PWA offline in a van picks the edge
 * back up without the user having to tap "Try again". Backoff caps at
 * 60 s to keep retries visible to the operator.
 */
export function EdgeConnectionError(): JSX.Element {
  const { refresh } = useAuth();
  const [attempt, setAttempt] = useState(0);
  const [nextRetryMs, setNextRetryMs] = useState<number>(5_000);

  useEffect(() => {
    /* 5 s, 10 s, 20 s, 40 s, 60 s, 60 s, … — doubles until the cap.
     * refresh() resolves back to AUTHENTICATED (or 401) on success,
     * which unmounts this screen; on failure the attempt counter
     * increments and the next timer schedules. */
    const delay = Math.min(60_000, 5_000 * Math.pow(2, attempt));
    setNextRetryMs(delay);
    const timer = setTimeout(() => {
      void refresh();
      setAttempt((n) => n + 1);
    }, delay);
    return () => clearTimeout(timer);
  }, [attempt, refresh]);

  return (
    <div className="der-centered">
      <Card className="der-edge-error-card" dataTest="edge-error-card">
        <NoticeBox error title="DER edge runtime is unreachable" dataTest="edge-error-notice">
          The DER edge runtime at this origin did not respond. This is a local
          issue, not a central or internet outage.
        </NoticeBox>
        <ul>
          <li>Check that the DER server is running on the edge host.</li>
          <li>Confirm NGINX (or the dev proxy) is routing <code>/edge-api/v1</code> to the DER server.</li>
          <li>Ask the edge administrator to check <code>/var/log/der</code> and systemd status.</li>
        </ul>
        <div className="der-edge-error-actions">
          <Button primary
                  onClick={() => { setAttempt((n) => n + 1); void refresh(); }}
                  dataTest="edge-error-retry">
            Try again now
          </Button>
          <span className="der-edge-error-hint"
                data-test="edge-error-auto-retry"
                style={{ marginLeft: 12, fontSize: 13, opacity: 0.7 }}>
            Auto-retrying every {Math.round(nextRetryMs / 1000)} s
          </span>
        </div>
      </Card>
    </div>
  );
}
