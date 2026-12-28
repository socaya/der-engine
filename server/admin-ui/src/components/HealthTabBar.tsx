import { Link, useLocation } from 'react-router-dom';
import { UiIcon, type UiIconId } from './UiIcon';

/** Subtle in-page segmented switcher for System Health, Metrics, Storage & Host Hardware. */
const TABS: ReadonlyArray<{
  to: string;
  label: string;
  hint: string;
  icon: UiIconId;
  matches: (p: string) => boolean;
}> = [
  { to: '/monitoring/health', label: 'Service health', icon: 'health',
    hint: 'Check whether DER services and the local database are running smoothly',
    matches: (p) => p === '/monitoring/health' || p.startsWith('/monitoring/health/') },
  { to: '/monitoring/metrics', label: 'Metrics', icon: 'analytics',
    hint: 'System counters for CPU, memory, requests, and sync throughput',
    matches: (p) => p.startsWith('/monitoring/metrics') },
  { to: '/monitoring/storage', label: 'Storage', icon: 'storage',
    hint: 'Disk and PostgreSQL database space usage',
    matches: (p) => p.startsWith('/monitoring/storage') },
  { to: '/system/hardware', label: 'Host hardware', icon: 'workstation',
    hint: 'Edge computer CPU, RAM, thermals, and disk details',
    matches: (p) => p.startsWith('/system/hardware') },
];

export function HealthTabBar(): JSX.Element {
  const loc = useLocation();
  return (
    <div className="ea-subnav"
         data-test="health-tabs"
         role="tablist"
         aria-label="System health sections">
      {TABS.map((t) => {
        const active = t.matches(loc.pathname);
        return (
          <Link key={t.to}
                to={t.to}
                data-test={`health-tab-${t.label.toLowerCase().replace(/\s+/g, '-')}`}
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
