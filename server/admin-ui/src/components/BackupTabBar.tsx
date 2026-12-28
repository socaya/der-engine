import { Link, useLocation } from 'react-router-dom';
import { UiIcon, type UiIconId } from './UiIcon';

/** Subtle in-page segmented switcher for Backup, Restore & Recovery. */
const TABS: ReadonlyArray<{
  to: string;
  label: string;
  hint: string;
  icon: UiIconId;
  matches: (p: string) => boolean;
}> = [
  { to: '/backup', label: 'Backups', icon: 'backup',
    hint: 'Create, download, and verify local database backups',
    matches: (p) => p === '/backup' || p.startsWith('/backup/') },
  { to: '/restore', label: 'Restore', icon: 'restore',
    hint: 'Restore DER data from a saved or uploaded backup archive',
    matches: (p) => p === '/restore' || p.startsWith('/restore/') },
  { to: '/recovery', label: 'Recovery tools', icon: 'recovery',
    hint: 'Emergency metadata resync and point-in-time recovery checks',
    matches: (p) => p === '/recovery' || p.startsWith('/recovery/') },
];

export function BackupTabBar(): JSX.Element {
  const loc = useLocation();
  return (
    <div className="ea-subnav"
         data-test="backup-tabs"
         role="tablist"
         aria-label="Backup sections">
      {TABS.map((t) => {
        const active = t.matches(loc.pathname);
        return (
          <Link key={t.to}
                to={t.to}
                data-test={`backup-tab-${t.label.toLowerCase().replace(/\s+/g, '-')}`}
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
