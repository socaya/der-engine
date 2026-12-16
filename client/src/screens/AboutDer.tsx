import { useEffect, useState, type ReactNode } from 'react';
import { Link } from 'react-router-dom';
import * as edgeApi from '../api/edgeApi';
import type { HealthResponse } from '../api/edgeApi';
import { ErrorBlock, LoadingBlock } from '../components/ScreenStates';

export interface AboutDerProps {
  readonly api?: Pick<typeof edgeApi, 'health'>;
}

/**
 * About DER — full-page professional profile of the edge runtime.
 *
 * Layout fits the viewport (topbar + breadcrumb + 16 px padding
 * accounted for); content is ~90 vh tall so an operator doesn't
 * have to scroll to see what DER is and which build this device is
 * talking to. The build-info strip at the bottom pulls from
 * /edge-api/v1/system/health so a support call can confirm the
 * exact runtime without shell access.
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
      <header style={HERO}>
        <div style={HERO_TEXT}>
          <p style={EYEBROW}>DHIS2 Edge Runtime</p>
          <h1 data-test="about-der-heading" style={TITLE}>
            Capture on the edge. Sync when the link is up.
          </h1>
          <p style={SUBTITLE}>
            DER is DHIS2's offline-first edge runtime for frontline
            facilities. It mounts next to the people doing the work,
            captures routine and case-level data locally, and
            reconciles with central DHIS2 on its own schedule —
            without blocking field capture on upstream connectivity.
          </p>
        </div>
        <div aria-hidden="true" style={HERO_MARK}>
          <svg viewBox="0 0 64 64" width="72" height="72" fill="none"
               stroke="currentColor" strokeWidth="2"
               strokeLinecap="round" strokeLinejoin="round">
            <circle cx="32" cy="32" r="28" />
            <path d="M14 32h36 M32 14v36 M20 20l24 24 M44 20L20 44" opacity="0.35" />
          </svg>
        </div>
      </header>

      <section style={PILLAR_GRID}
               aria-label="What DER is built to achieve">
        <Pillar
          testId="about-der-pillar-offline"
          title="Offline-first capture"
          glyph="M4 16a8 8 0 0 1 16 0 M8 20a4 4 0 0 1 8 0 M12 24h.01">
          A progressive web app that queues every write locally and
          drains it when connectivity returns. Operators keep working
          through flaky Wi-Fi, LAN-only days, and full outages.
        </Pillar>
        <Pillar
          testId="about-der-pillar-controlled-sync"
          title="Controlled synchronisation"
          glyph="M20 12a8 8 0 1 1-2.34-5.66 L20 8 M14 4h6v6">
          The edge batches outbound writes and sends them to central
          DHIS2 on an operator-chosen cadence — manual, instant, or
          scheduled — with bulk dispatch, conflict isolation and
          per-domain controls.
        </Pillar>
        <Pillar
          testId="about-der-pillar-workflow"
          title="Device-aware workflow"
          glyph="M4 5h6v6H4z M14 13h6v6h-6z M10 8h8 M12 11v2">
          Multi-step capture workflows route individual steps to
          specific devices or roles. Approvals, device revocation and
          reassignment are first-class — a revoked device unblocks
          cleanly instead of silently stalling runs.
        </Pillar>
        <Pillar
          testId="about-der-pillar-mesh"
          title="Peer-to-peer mesh"
          glyph="M5 12a12 12 0 0 1 14 0 M8 15a7 7 0 0 1 8 0 M11 18a2 2 0 0 1 2 0 M12 21h.01">
          Devices exchange journal records directly over the LAN
          when there's no edge or central link. Capture doesn't stop
          when the uplink does — paired peers keep the work moving.
        </Pillar>
      </section>

      {err ? (
        <ErrorBlock title="Could not read edge version"
                    testId="about-der-error">{err}</ErrorBlock>
      ) : !h ? (
        <LoadingBlock testId="about-der-loading" />
      ) : (
        <footer style={BUILD_STRIP}
                data-test="about-der-card"
                aria-label="This edge's build">
          <BuildCell label="Service"
                     testId="about-der-service">{h.service}</BuildCell>
          <BuildCell label="Status"
                     testId="about-der-status">{h.status}</BuildCell>
          <BuildCell label="DER version"
                     testId="about-der-version"><code>{h.version}</code></BuildCell>
          <BuildCell label="DHIS2 integrated"
                     testId="about-der-integrated">{h.dhis2Integrated ? 'yes' : 'no'}</BuildCell>
          <BuildCell label="DHIS2 reference"
                     testId="about-der-dhis2-version">
            <code>{h.dhis2Reference?.version ?? '—'}</code>
          </BuildCell>
          <BuildCell label="Last probe"
                     testId="about-der-timestamp">
            <code>{h.timestamp}</code>
          </BuildCell>
        </footer>
      )}

      <p style={FOOTNOTE}>
        Need operator help?{' '}
        <Link to="/help" data-test="about-der-help-link"
              style={{ color: 'var(--der-brand-500)', fontWeight: 600 }}>
          Help &amp; documentation
        </Link>
      </p>
    </div>
  );
}

function Pillar({
  title, glyph, testId, children,
}: {
  title: string;
  glyph: string;
  testId: string;
  children: ReactNode;
}): JSX.Element {
  return (
    <article style={PILLAR} data-test={testId}>
      <span aria-hidden="true" style={PILLAR_GLYPH}>
        <svg viewBox="0 0 24 24" width="24" height="24" fill="none"
             stroke="currentColor" strokeWidth="1.8"
             strokeLinecap="round" strokeLinejoin="round">
          <path d={glyph} />
        </svg>
      </span>
      <h2 style={PILLAR_TITLE}>{title}</h2>
      <p style={PILLAR_BODY}>{children}</p>
    </article>
  );
}

function BuildCell({
  label, testId, children,
}: {
  label: string;
  testId: string;
  children: ReactNode;
}): JSX.Element {
  return (
    <div style={BUILD_CELL}>
      <div style={BUILD_LABEL}>{label}</div>
      <div data-test={testId} style={BUILD_VALUE}>{children}</div>
    </div>
  );
}

/* --- styles (co-located to keep this page self-contained) --- */

const PAGE: React.CSSProperties = {
  display: 'grid',
  gridTemplateRows: 'auto 1fr auto auto',
  gap: 24,
  /* Topbar 56 + breadcrumb 36 + shell padding 16+24 ≈ 132 */
  minHeight: 'calc(100vh - 132px)',
  padding: '8px 4px',
};

const HERO: React.CSSProperties = {
  display: 'flex',
  alignItems: 'center',
  justifyContent: 'space-between',
  gap: 24,
  padding: '12px 24px 20px',
  borderBottom: '1px solid var(--der-border-subtle)',
};

const HERO_TEXT: React.CSSProperties = {
  maxWidth: 780,
  display: 'flex',
  flexDirection: 'column',
  gap: 10,
};

const EYEBROW: React.CSSProperties = {
  margin: 0,
  fontSize: 12,
  letterSpacing: '0.12em',
  textTransform: 'uppercase',
  fontWeight: 600,
  color: 'var(--der-brand-500)',
};

const TITLE: React.CSSProperties = {
  margin: 0,
  fontSize: 30,
  lineHeight: 1.2,
  fontWeight: 600,
  letterSpacing: '-0.015em',
  color: 'var(--der-ink-900)',
};

const SUBTITLE: React.CSSProperties = {
  margin: 0,
  fontSize: 15,
  lineHeight: 1.6,
  color: 'var(--der-ink-700)',
};

const HERO_MARK: React.CSSProperties = {
  flexShrink: 0,
  color: 'var(--der-brand-500)',
};

const PILLAR_GRID: React.CSSProperties = {
  display: 'grid',
  gridTemplateColumns: 'repeat(auto-fit, minmax(240px, 1fr))',
  gap: 16,
  padding: '0 24px',
};

const PILLAR: React.CSSProperties = {
  background: 'var(--der-surface)',
  border: '1px solid var(--der-border-subtle)',
  padding: 18,
  display: 'flex',
  flexDirection: 'column',
  gap: 8,
};

const PILLAR_GLYPH: React.CSSProperties = {
  display: 'inline-flex',
  width: 36,
  height: 36,
  alignItems: 'center',
  justifyContent: 'center',
  background: 'var(--der-primary-wash, #f0f6fd)',
  color: 'var(--der-brand-500)',
  borderRadius: 6,
};

const PILLAR_TITLE: React.CSSProperties = {
  margin: '4px 0 0',
  fontSize: 15,
  fontWeight: 600,
  color: 'var(--der-ink-900)',
};

const PILLAR_BODY: React.CSSProperties = {
  margin: 0,
  fontSize: 13.5,
  lineHeight: 1.55,
  color: 'var(--der-ink-700)',
};

const BUILD_STRIP: React.CSSProperties = {
  display: 'grid',
  gridTemplateColumns: 'repeat(auto-fit, minmax(160px, 1fr))',
  gap: 2,
  padding: '12px 24px',
  background: 'var(--der-surface-muted, #edf1f7)',
  border: '1px solid var(--der-border-subtle)',
};

const BUILD_CELL: React.CSSProperties = {
  padding: '8px 12px',
  display: 'flex',
  flexDirection: 'column',
  gap: 2,
};

const BUILD_LABEL: React.CSSProperties = {
  fontSize: 11,
  letterSpacing: '0.08em',
  textTransform: 'uppercase',
  color: 'var(--der-ink-500)',
  fontWeight: 600,
};

const BUILD_VALUE: React.CSSProperties = {
  fontSize: 14,
  color: 'var(--der-ink-900)',
  wordBreak: 'break-all',
};

const FOOTNOTE: React.CSSProperties = {
  margin: '0 24px',
  fontSize: 13,
  color: 'var(--der-ink-500)',
};
