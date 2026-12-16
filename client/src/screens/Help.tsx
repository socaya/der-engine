import { Card } from '@dhis2/ui';
import { Link } from 'react-router-dom';

/** Operator help index. No external internet; every link either
 *  points at a local DER route or uses a mailto: scheme so a field
 *  tablet without upstream connectivity still works. */
export function Help(): JSX.Element {
  return (
    <div className="der-help" data-test="help-root">
      <h1 data-test="help-heading">Help &amp; documentation</h1>

      <Card dataTest="help-card">
        <div style={{ padding: '4px 4px 8px' }}>
          <h2 style={{ margin: '0 0 8px', fontSize: 15 }}>Common tasks</h2>
          <ul style={{ marginTop: 4, paddingLeft: 20, lineHeight: 1.7 }}>
            <li><Link to="/aggregate/datasets">Capture an aggregate report</Link></li>
            <li><Link to="/apps/capture">Capture an event or TEI</Link></li>
            <li><Link to="/apps/workflow-capture">Continue a workflow run</Link></li>
            <li><Link to="/drafts">Resume a saved draft</Link></li>
            <li><Link to="/queue">Check what's queued offline</Link></li>
            <li><Link to="/review">Review submitted work</Link></li>
          </ul>
        </div>
      </Card>

      <Card dataTest="help-support">
        <div style={{ padding: '4px 4px 8px' }}>
          <h2 style={{ margin: '0 0 8px', fontSize: 15 }}>When something's wrong</h2>
          <p style={{ margin: '0 0 8px' }}>
            Start with the status surfaces — they tell you where the problem is:
          </p>
          <ul style={{ paddingLeft: 20, lineHeight: 1.7 }}>
            <li><Link to="/dhis2/status">DHIS2 status</Link> — is central reachable, which version?</li>
            <li><Link to="/sync/status">Sync status</Link> — journal worker, drift, scheduled runs</li>
            <li><Link to="/network/status">Network status</Link> — Wi-Fi + LAN + access point</li>
            <li><Link to="/storage">DER storage</Link> — vault + offline cache health</li>
            <li><Link to="/peers">Peer devices</Link> — P2P mesh state</li>
          </ul>
        </div>
      </Card>

      <Card dataTest="help-escalate">
        <div style={{ padding: '4px 4px 8px' }}>
          <h2 style={{ margin: '0 0 8px', fontSize: 15 }}>Escalate</h2>
          <p style={{ margin: 0 }}>
            Still stuck?{' '}
            <a href="mailto:support@der.local"
               data-test="help-contact-support">Email the edge administrator</a>
            {' '}with a short description, the time it happened, and (if you can)
            a screenshot of the failing screen.
          </p>
        </div>
      </Card>

      <p style={{ marginTop: 8, fontSize: 13, opacity: 0.7 }}>
        See also <Link to="/help/about" data-test="help-about-link">About DER</Link>
        {' '}for the version this device is running.
      </p>
    </div>
  );
}
