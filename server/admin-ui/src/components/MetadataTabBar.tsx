import { Link, useLocation } from 'react-router-dom';
import { UiIcon, type UiIconId } from './UiIcon';

/** Contextual sub-navigation for the Metadata sub-cluster (Catalogue,
 *  Snapshots, Changes, Sync). Hidden on /dhis2/compat to avoid stacked
 *  tab bars now that Compatibility is a top-level Central DHIS2 tab. */
const TABS: ReadonlyArray<{
  to: string;
  label: string;
  hint: string;
  icon: UiIconId;
  matches: (p: string) => boolean;
}> = [
  { to: '/dhis2/metadata', label: 'Catalogue', icon: 'metadata',
    hint: 'Read-only mirror of DHIS2 reference metadata',
    matches: (p) => p === '/dhis2/metadata'
      || (p.startsWith('/dhis2/metadata/') && !p.startsWith('/dhis2/metadata-')) },
  { to: '/metadata/snapshots', label: 'Snapshots', icon: 'history',
    hint: 'Point-in-time snapshots of the DHIS2 metadata catalogue',
    matches: (p) => p.startsWith('/metadata/snapshots') },
  { to: '/dhis2/metadata-drift', label: 'Drift & changes', icon: 'drift',
    hint: 'Delta between the two most recent snapshots',
    matches: (p) => p.startsWith('/dhis2/metadata-drift') },
  { to: '/dhis2/metadata-sync', label: 'Pull metadata', icon: 'pull',
    hint: 'Pull latest metadata from DHIS2 central',
    matches: (p) => p.startsWith('/dhis2/metadata-sync') },
];

export function MetadataTabBar(): JSX.Element | null {
  const loc = useLocation();
  if (loc.pathname === '/dhis2/compat' || loc.pathname.startsWith('/dhis2/compat-')) {
    return null;
  }
  return (
    <div className="der-pill-group"
         data-test="metadata-tabs"
         role="tablist"
         aria-label="Metadata sub-navigation"
         style={{
           display: 'flex',
           flexWrap: 'wrap',
           gap: 6,
           justifyContent: 'flex-end',
           marginBottom: 10,
         }}>
      {TABS.map((t) => {
        const active = t.matches(loc.pathname);
        return (
          <Link key={t.to}
                to={t.to}
                data-test={`metadata-tab-${t.label.toLowerCase()}`}
                title={t.hint}
                role="tab"
                aria-selected={active}
                className={'ea-btn ea-btn--sm'
                  + (active ? ' ea-btn--primary' : ' ea-btn--ghost')}>
            <UiIcon icon={t.icon} size={14} />
            <span>{t.label}</span>
          </Link>
        );
      })}
    </div>
  );
}
