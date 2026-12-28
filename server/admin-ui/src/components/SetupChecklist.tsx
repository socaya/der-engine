import { useState } from 'react';
import { Link } from 'react-router-dom';
import { UiIcon } from './UiIcon';

export interface SetupChecklistProps {
  readonly dhis2Configured: boolean;
  readonly dhis2Reachable: boolean;
  readonly facilityBound: boolean;
  readonly facilityName?: string | null;
  readonly hasSyncedJobs: boolean;
  readonly approvedDeviceCount: number;
}

/**
 * Guided first-run checklist shown on the Overview screen whenever a newly
 * deployed DER Server is missing core site setup (Central DHIS2 connection
 * or Facility assignment). Automatically hides once core setup is complete.
 */
export function SetupChecklist({
  dhis2Configured,
  dhis2Reachable,
  facilityBound,
  facilityName,
  hasSyncedJobs,
  approvedDeviceCount,
}: SetupChecklistProps): JSX.Element | null {
  const [dismissed, setDismissed] = useState(false);

  const coreReady = dhis2Configured && facilityBound;
  if (coreReady || dismissed) return null;

  const steps = [
    {
      id: 'connect',
      done: dhis2Configured && dhis2Reachable,
      title: '1. Connect Central DHIS2',
      desc: dhis2Configured
        ? (dhis2Reachable ? 'Connected to Central DHIS2.' : 'Server URL saved — test connection when online.')
        : 'Enter your Central DHIS2 server URL and credentials.',
      to: '/dhis2',
    },
    {
      id: 'facility',
      done: facilityBound,
      title: '2. Assign this facility',
      desc: facilityBound
        ? `Bound to ${facilityName ?? 'facility'}.`
        : 'Bind this DER server to its DHIS2 organisation unit.',
      to: '/dhis2/organisation-unit',
    },
    {
      id: 'metadata',
      done: hasSyncedJobs,
      title: '3. Pull DHIS2 metadata',
      desc: hasSyncedJobs
        ? 'Initial sync jobs have run.'
        : 'Download datasets, programs, and forms for offline capture.',
      to: '/dhis2/metadata-sync',
    },
    {
      id: 'devices',
      done: approvedDeviceCount > 0,
      title: '4. Approve a capture device',
      desc: approvedDeviceCount > 0
        ? `${approvedDeviceCount} device${approvedDeviceCount === 1 ? '' : 's'} approved.`
        : 'Enrol and approve a facility tablet or phone.',
      to: '/devices',
    },
  ];

  const completed = steps.filter((s) => s.done).length;

  return (
    <section className="ea-setup-checklist" data-test="setup-checklist" aria-label="Facility setup checklist">
      <div className="ea-setup-checklist__head">
        <div>
          <h2 className="ea-setup-checklist__title">
            Finish setting up this DER Server ({completed} of {steps.length} complete)
          </h2>
          <p className="ea-setup-checklist__sub">
            Complete these steps so clinic staff can capture DHIS2 data offline and sync reliably.
          </p>
        </div>
        <button
          type="button"
          className="ea-btn ea-btn--ghost ea-btn--sm"
          data-test="setup-checklist-dismiss"
          onClick={() => setDismissed(true)}
        >
          Dismiss
        </button>
      </div>
      <div className="ea-setup-steps">
        {steps.map((step) => (
          <Link
            key={step.id}
            to={step.to}
            className={'ea-setup-step' + (step.done ? ' ea-setup-step--done' : '')}
            data-test={`setup-step-${step.id}`}
          >
            <span className="ea-setup-step__badge" aria-hidden="true">
              {step.done ? <UiIcon icon="check" size={14} /> : step.title[0]}
            </span>
            <span className="ea-setup-step__body">
              <span className="ea-setup-step__title">{step.title}</span>
              <span className="ea-setup-step__desc">{step.desc}</span>
            </span>
          </Link>
        ))}
      </div>
    </section>
  );
}
