import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { UiIcon } from '../components/UiIcon';
import { useFocusTrap } from '../components/useFocusTrap';

/** Guided tour shown on first operator sign-in. Stores
 *  "tour.dismissed=true" in user_preference so it never shows
 *  twice for the same operator. Aligned with the 6-group console IA. */
export function OnboardingTour(): JSX.Element | null {
  const [open, setOpen]     = useState(false);
  const [step, setStep]     = useState(0);
  const modalRef = useFocusTrap<HTMLDivElement>({
    active: open,
    onClose: () => dismiss(),
  });

  useEffect(() => {
    fetch('/edge-api/v1/user-prefs', { credentials: 'include' })
      .then((r) => r.ok ? r.json() : { prefs: {} })
      .then((b) => {
        if (!b.prefs || b.prefs['tour.dismissed'] !== 'true') setOpen(true);
      })
      .catch(() => undefined);
  }, []);

  function dismiss(): void {
    setOpen(false);
    fetch('/edge-api/v1/user-prefs/tour.dismissed', {
      method: 'POST', credentials: 'include',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ value: 'true' }),
    }).catch(() => undefined);
  }

  if (!open) return null;

  const steps = [
    {
      title: 'Welcome to DER Server',
      body: (
        <p>
          DER keeps your facility capturing DHIS2 data smoothly even when
          internet or Central DHIS2 is unavailable. This quick 5-step guide
          introduces the 6 areas in your sidebar. You can skip at any time.
        </p>
      ),
    },
    {
      title: 'Overview & Setup Checklist',
      body: (
        <>
          <p>
            <strong>Overview</strong> answers three questions in seconds: is DER
            running, is Central DHIS2 connected, and does anything need your
            action right now? If your facility isn&apos;t configured yet, follow the
            guided Setup Checklist at the top.
          </p>
          <p>
            <Link to="/" onClick={dismiss} className="ea-link-btn">Open Overview →</Link>
          </p>
        </>
      ),
    },
    {
      title: 'Data, Workflows & Sync',
      body: (
        <>
          <p>
            Use <strong>Data &amp; Workflows</strong> to inspect locally saved
            Aggregate, Event, and Tracker records. Open <strong>Sync &amp; Conflicts</strong>{' '}
            to monitor the sync queue, push data to Central DHIS2, or resolve any
            items marked <em>Needs Review</em>.
          </p>
          <p>
            <Link to="/sync" onClick={dismiss} className="ea-link-btn">Open Sync &amp; Conflicts →</Link>
          </p>
        </>
      ),
    },
    {
      title: 'Devices & Network',
      body: (
        <>
          <p>
            <strong>Devices &amp; Network</strong> lets you approve handheld
            tablets and phones, manage the facility Wi-Fi access point, and
            inspect peer exchange with neighbouring sites.
          </p>
          <p>
            <Link to="/devices" onClick={dismiss} className="ea-link-btn">Open Devices &amp; Network →</Link>
          </p>
        </>
      ),
    },
    {
      title: "You're ready to go",
      body: (
        <>
          <p>
            Keep an eye on the status badge in the top bar — even when Central
            DHIS2 is unreachable, local capture continues safely and syncs
            automatically once connectivity returns.
          </p>
          <p>
            Tip: Press <kbd>⌘K</kbd> (or <kbd>Ctrl+K</kbd>) anytime to jump
            straight to any screen, backup tool, or setting.
          </p>
        </>
      ),
    },
  ];

  const current = steps[step];
  const isLast = step === steps.length - 1;

  return (
    <div className="ea-tour-overlay"
         role="dialog" aria-modal="true" aria-labelledby="onboarding-title">
      <div className="ea-tour-modal" ref={modalRef}>
        <div className="ea-tour-head">
          <UiIcon icon="overview" size={16} />
          <h2 id="onboarding-title" className="ea-tour-title">
            {current.title}
          </h2>
          <span className="ea-tour-step">Step {step + 1} of {steps.length}</span>
        </div>
        <div className="ea-tour-body">
          {current.body}
        </div>
        <div className="ea-tour-progress" aria-hidden="true">
          {steps.map((_, i) => (
            <span
              key={i}
              className={'ea-tour-progress-bar' + (i <= step ? ' ea-tour-progress-bar--active' : '')}
            />
          ))}
        </div>
        <div className="ea-tour-foot">
          <button type="button" className="ea-link-btn" onClick={dismiss}
                  aria-label="Skip the onboarding tour">
            Skip tour
          </button>
          <div className="ea-tour-actions">
            {step > 0 && (
              <button type="button" className="ea-btn ea-btn--ghost ea-btn--sm"
                      onClick={() => setStep(step - 1)}>Back</button>
            )}
            {!isLast ? (
              <button type="button" className="ea-btn ea-btn--primary ea-btn--sm"
                      onClick={() => setStep(step + 1)}>Next</button>
            ) : (
              <button type="button" className="ea-btn ea-btn--primary ea-btn--sm"
                      onClick={dismiss}>Get started</button>
            )}
          </div>
        </div>
      </div>
    </div>
  );
}
