import { useEffect, useState, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import * as edgeApi from '../api/edgeApi';
import type { HealthResponse } from '../api/edgeApi';
import { ErrorBlock, LoadingBlock } from '../components/ScreenStates';

export interface AboutDerProps {
  readonly api?: Pick<typeof edgeApi, 'health'>;
}

/**
 * About DER — long-form profile of the edge runtime for the people
 * who use it. Written as prose, not a pitch deck: who built it, what
 * it does, where its boundaries are, and which build this device is
 * talking to.
 */
export function AboutDer({ api = edgeApi }: AboutDerProps = {}): JSX.Element {
  const [h, setH] = useState<HealthResponse | null>(null);
  const [err, setErr] = useState<string | null>(null);

  useEffect(() => {
    api.health()
      .then((r) => setH(r))
      .catch((e: unknown) => setErr(e instanceof Error ? e.message : String(e)));
  }, [api]);

  return (
    <div className="der-about" data-test="about-der" style={PAGE}>
      <header style={HEADER}>
        <p style={EYEBROW}>About</p>
        <h1 data-test="about-der-heading" style={TITLE}>DHIS2 Edge Runtime</h1>
      </header>

      <div style={PROSE}>
        <p style={LEDE}>
          DER is an edge runtime for DHIS2. It runs next to the people
          doing the capture — at a health facility, in a clinic, or on
          a fieldworker's tablet — and takes responsibility for the
          two things routine health information systems most often
          get wrong in the field: reliable local capture when the
          network is down, and orderly reconciliation with the
          national server when it is up.
        </p>

        <Section title="What it does">
          <p>
            Operators sign in on a web browser and work the way they
            already do in DHIS2: aggregate reports by dataset and
            period, programme events, tracked-entity enrolments and
            stage events, and multi-step workflow runs that route
            case records across devices and roles. Every write lands
            first in a local journal on the edge, and only afterwards
            is pushed to central DHIS2 — on a schedule the facility's
            administrator chooses, not on every keystroke.
          </p>
          <p>
            Behind the capture surface sits the edge server. It owns
            the journal, the queue of outbound writes, the device and
            user registry, the workflow definitions, and the audit
            trail. Administrators work through a separate console on
            the server; the client app you are reading this in is for
            capture.
          </p>
        </Section>

        <Section title="Why it exists">
          <p>
            Central DHIS2 is usually healthy, but facility
            connectivity is not. Teams lose work because their browser
            tab needed to talk to the national server to save a form,
            or because a flaky uplink meant half a day of entries
            never landed. DER inverts that assumption: capture is
            local, synchronisation is a background concern, and the
            operator sees clear signals when either side is unwell
            instead of silent failures.
          </p>
          <p>
            It is designed for places where the network drops for
            minutes or hours at a time, where several workers share a
            single tablet, where devices need to pass partial work
            between each other over the facility LAN, and where an
            administrator needs a defensible record of who captured
            what, from which device, and whether central ever
            acknowledged it.
          </p>
        </Section>

        <Section title="What it is not">
          <p>
            DER is not a replacement for central DHIS2. It does not
            own the canonical metadata, the final aggregate values,
            or the long-term analytics. It is an edge: it captures,
            batches, reconciles and hands off. Metadata management,
            system-wide reports, and the dashboards your programme
            officers read still live on the central instance.
          </p>
          <p>
            It is also not a mobile app in the app-store sense. The
            client is a progressive web app that installs to the
            device like a native app would, but it is built from the
            same code regardless of whether you open it in a browser,
            as an installed PWA, or inside an administrator-provisioned
            kiosk.
          </p>
        </Section>

        <Section title="Project &amp; provenance">
          <p>
            DER is an open implementation of the DHIS2 edge-runtime
            concept, developed as part of the MSDCSE research
            programme at Makerere University. It is tracked against
            DHIS2's own release cadence (2.41 through 2.44 at the
            time of writing) and is intended to be useful in both
            routine service delivery and controlled research
            deployments.
          </p>
          <p>
            The software is open source. Operational questions should
            go to the edge administrator in the first instance; see{' '}
            <Link to="/help" data-test="about-der-help-link" style={LINK}>
              Help &amp; documentation
            </Link>{' '}
            for support channels and common tasks.
          </p>
        </Section>
      </div>

      {err ? (
        <ErrorBlock title="Could not read edge version"
                    testId="about-der-error">{err}</ErrorBlock>
      ) : !h ? (
        <LoadingBlock testId="about-der-loading" />
      ) : (
        <section data-test="about-der-card"
                 aria-label="This edge runtime"
                 style={BUILD_STRIP}>
          <h2 style={BUILD_HEAD}>This edge</h2>
          <dl style={BUILD_DL}>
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
            <dd data-test="about-der-timestamp"><code>{h.timestamp}</code></dd>
          </dl>
        </section>
      )}
    </div>
  );
}

function Section({ title, children }: { title: ReactNode; children: ReactNode }): JSX.Element {
  return (
    <section style={SECTION}>
      <h2 style={SECTION_TITLE}>{title}</h2>
      {children}
    </section>
  );
}

/* --- styles --- */

const PAGE: React.CSSProperties = {
  display: 'grid',
  gridTemplateRows: 'auto 1fr auto',
  gap: 20,
  minHeight: 'calc(100vh - 132px)',
  padding: '8px 4px',
};

const HEADER: React.CSSProperties = {
  width: '100%',
  maxWidth: 760,
  margin: '0 auto',
  padding: '12px 24px 10px',
  borderBottom: '1px solid var(--der-border-subtle)',
};

const EYEBROW: React.CSSProperties = {
  margin: 0,
  fontSize: 12,
  letterSpacing: '0.12em',
  textTransform: 'uppercase',
  fontWeight: 600,
  color: 'var(--der-ink-500)',
};

const TITLE: React.CSSProperties = {
  margin: '4px 0 0',
  fontSize: 26,
  lineHeight: 1.2,
  fontWeight: 600,
  letterSpacing: '-0.015em',
  color: 'var(--der-ink-900)',
};

const PROSE: React.CSSProperties = {
  width: '100%',
  maxWidth: 760,
  margin: '0 auto',
  padding: '4px 24px 0',
  color: 'var(--der-ink-800)',
  fontSize: 14.5,
  lineHeight: 1.65,
  display: 'flex',
  flexDirection: 'column',
  gap: 18,
};

const LEDE: React.CSSProperties = {
  margin: 0,
  fontSize: 15.5,
  lineHeight: 1.65,
  color: 'var(--der-ink-900)',
};

const SECTION: React.CSSProperties = {
  display: 'flex',
  flexDirection: 'column',
  gap: 8,
};

const SECTION_TITLE: React.CSSProperties = {
  margin: '4px 0 0',
  fontSize: 14,
  fontWeight: 600,
  letterSpacing: '0.02em',
  color: 'var(--der-ink-900)',
  textTransform: 'none',
};

const BUILD_STRIP: React.CSSProperties = {
  width: '100%',
  maxWidth: 760,
  margin: '0 auto',
  padding: '12px 24px',
  borderTop: '1px solid var(--der-border-subtle)',
  color: 'var(--der-ink-800)',
};

const BUILD_HEAD: React.CSSProperties = {
  margin: '0 0 8px',
  fontSize: 11,
  letterSpacing: '0.1em',
  textTransform: 'uppercase',
  fontWeight: 600,
  color: 'var(--der-ink-500)',
};

const BUILD_DL: React.CSSProperties = {
  margin: 0,
  display: 'grid',
  gridTemplateColumns: 'repeat(auto-fit, minmax(180px, 1fr))',
  rowGap: 6,
  columnGap: 24,
  fontSize: 13,
};

const LINK: React.CSSProperties = {
  color: 'var(--der-brand-500)',
  fontWeight: 600,
};
