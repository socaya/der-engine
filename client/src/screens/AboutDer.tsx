import { useEffect, useState } from 'react';
import { Card } from '@dhis2/ui';
import { Link } from 'react-router-dom';
import * as edgeApi from '../api/edgeApi';
import type { HealthResponse } from '../api/edgeApi';
import { ErrorBlock, LoadingBlock } from '../components/ScreenStates';

export interface AboutDerProps {
  readonly api?: Pick<typeof edgeApi, 'health'>;
}

/** Operator-visible version + build info for the DER edge this
 *  client is talking to. Reads /edge-api/v1/system/health so the
 *  admin / support person can confirm which build the tablet is on
 *  without needing shell access. */
export function AboutDer({ api = edgeApi }: AboutDerProps = {}): JSX.Element {
  const [h, setH] = useState<HealthResponse | null>(null);
  const [err, setErr] = useState<string | null>(null);

  useEffect(() => {
    api.health()
      .then((r) => setH(r))
      .catch((e: unknown) => setErr(e instanceof Error ? e.message : String(e)));
  }, [api]);

  if (err) return <ErrorBlock title="Could not read edge version"
                              testId="about-der-error">{err}</ErrorBlock>;
  if (!h) return <LoadingBlock testId="about-der-loading" />;

  return (
    <div className="der-about" data-test="about-der">
      <h1 data-test="about-der-heading">About DER</h1>

      <Card dataTest="about-der-card">
        <div style={{ padding: '4px 4px 8px' }}>
          <dl style={{ display: 'grid', gridTemplateColumns: 'auto 1fr',
                       gap: '6px 16px', margin: 0 }}>
            <dt>Service</dt>
            <dd data-test="about-der-service">{h.service}</dd>
            <dt>Status</dt>
            <dd data-test="about-der-status">{h.status}</dd>
            <dt>DER version</dt>
            <dd data-test="about-der-version"><code>{h.version}</code></dd>
            <dt>DHIS2 integrated</dt>
            <dd data-test="about-der-integrated">
              {h.dhis2Integrated ? 'yes' : 'no'}
            </dd>
            <dt>DHIS2 reference</dt>
            <dd data-test="about-der-dhis2-version">
              <code>{h.dhis2Reference?.version ?? '—'}</code>
            </dd>
            <dt>Last probe</dt>
            <dd data-test="about-der-timestamp">
              <code>{h.timestamp}</code>
            </dd>
          </dl>
        </div>
      </Card>

      <p style={{ marginTop: 12, fontSize: 13, opacity: 0.7 }}>
        DER is DHIS2's edge runtime — captures locally, syncs to
        central when the link is up. See the <Link to="/help">Help</Link>
        {' '}page for common tasks and status surfaces.
      </p>
    </div>
  );
}
