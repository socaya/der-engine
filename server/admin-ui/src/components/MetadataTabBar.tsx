import { Link, useLocation } from 'react-router-dom';
import { UiIcon, type UiIconId } from './UiIcon';

/** Subtle in-page segmented switcher for Metadata Catalogue, Snapshots, Changes & Pull. */
const TABS: ReadonlyArray<{
  to: string;
  label: string;
  hint: string;
  icon: UiIconId;
  matches: (p: string) => boolean;
}> = [
  { to: '/dhis2/metadata', label: 'Catalogue', icon: 'metadata',
    hint: 'Locally synced DHIS2 datasets, programs, and option sets',
    matches: (p) => p === '/dhis2/metadata'
      || (p.startsWith('/dhis2/metadata/') && !p.startsWith('/dhis2/metadata-')) },
  { to: '/metadata/snapshots', label: 'Snapshots', icon: 'history',
    hint: 'Point-in-time copies of synced DHIS2 metadata',
    matches: (p) => p.startsWith('/metadata/snapshots') },
  { to: '/dhis2/metadata-drift', label: 'Metadata changes', icon: 'drift',
    hint: 'Compare local metadata with the latest Central DHIS2 version',
    matches: (p) => p.startsWith('/dhis2/metadata-drift') },
  { to: '/dhis2/metadata-sync', label: 'Pull metadata', icon: 'pull',
    hint: 'Download the latest metadata from Central DHIS2',
    matches: (p) => p.startsWith('/dhis2/metadata-sync') },
];

export function MetadataTabBar(): JSX.Element | null {
  const loc = useLocation();
  if (loc.pathname === '/dhis2/compat' || loc.pathname.startsWith('/dhis2/compat-')) {
    return null;
  }
  return (
    <div className="ea-subnav"
         data-test="metadata-tabs"
         role="tablist"
         aria-label="Metadata sections">
      {TABS.map((t) => {
        const active = t.matches(loc.pathname);
        return (
          <Link key={t.to}
                to={t.to}
                data-test={`metadata-tab-${t.label.toLowerCase().replace(/\s+/g, '-')}`}
                title={t.hint}
                role="tab"
                aria-selected={active}
                className={'ea-subnav__item' + (active ? ' ea-subnav__item--active' : '')}>
            <UiIcon icon={t.icon} size={14} />
            <span>{t.label}</span>
          </Link>
        );
      })}
    </div>
  );
}
