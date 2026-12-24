import type { ReactNode } from 'react';

/**
 * Chart primitives used across admin-ui dashboards (Storage ring,
 * sync-activity bars, storage-breakdown donut, inline status dots).
 *
 * Extracted from screens/shared.tsx during Phase 6 decomposition.
 */

// ----- Progress ring -------------------------------------------------

export function Ring({ percent, label, size = 92, color = 'var(--der-primary)' }: {
  percent: number; label?: string; size?: number; color?: string;
}): JSX.Element {
  const r = size / 2 - 8;
  const c = 2 * Math.PI * r;
  const dash = (Math.min(100, Math.max(0, percent)) / 100) * c;
  return (
    <div className="ea-ring-wrap">
      <div className="ea-ring" style={{ width: size, height: size }}>
        <svg width={size} height={size} viewBox={`0 0 ${size} ${size}`}>
          <circle cx={size / 2} cy={size / 2} r={r} fill="none"
                  stroke="var(--der-border-subtle)" strokeWidth="8" />
          <circle cx={size / 2} cy={size / 2} r={r} fill="none"
                  stroke={color} strokeWidth="8" strokeLinecap="round"
                  strokeDasharray={`${dash} ${c}`}
                  transform={`rotate(-90 ${size / 2} ${size / 2})`} />
        </svg>
        <div className="ea-ring-text">
          <strong>{Math.round(percent)}%</strong>
        </div>
      </div>
      {label && <div className="ea-ring-label">{label}</div>}
    </div>
  );
}

// ----- Mini bar chart (sync activity 24h) ----------------------------

export function MiniBarChart({ bars, max }: {
  bars: ReadonlyArray<{ label: string; value: number }>;
  max?: number;
}): JSX.Element {
  const m = max ?? Math.max(1, ...bars.map((b) => b.value));
  return (
    <div className="ea-barchart">
      {bars.map((b) => (
        <div key={b.label} className="ea-barchart-col" title={`${b.label}: ${b.value}`}>
          <div className="ea-barchart-bar"
               style={{ height: `${Math.round((100 * b.value) / m)}%` }} />
          <div className="ea-barchart-label">{b.label}</div>
        </div>
      ))}
    </div>
  );
}

// ----- Donut / pie chart --------------------------------------------

export interface DonutSlice {
  readonly label: string;
  readonly value: number;
  readonly color: string;
}

/** Compact donut chart matching the standard DER dashboard idiom
 *  (same aesthetic as the Ring sync-progress indicator). Legend is
 *  rendered below the donut; slices with value 0 are skipped. */
export function Donut({ slices, size = 120, thickness = 18, caption }: {
  slices: ReadonlyArray<DonutSlice>;
  size?: number;
  thickness?: number;
  caption?: ReactNode;
}): JSX.Element {
  const total = slices.reduce((a, s) => a + s.value, 0);
  const r = (size - thickness) / 2;
  const c = size / 2;
  const circumference = 2 * Math.PI * r;
  let offset = 0;
  return (
    <div className="ea-donut">
      <svg width={size} height={size} viewBox={`0 0 ${size} ${size}`}
           role="img" aria-label="Donut chart">
        <circle cx={c} cy={c} r={r} fill="none"
                stroke="var(--der-border-subtle, #e5e7eb)"
                strokeWidth={thickness} />
        {total > 0 && slices.filter((s) => s.value > 0).map((s) => {
          const frac = s.value / total;
          const seg = frac * circumference;
          const arc = (
            <circle key={s.label} cx={c} cy={c} r={r} fill="none"
                    stroke={s.color} strokeWidth={thickness}
                    strokeDasharray={`${seg} ${circumference - seg}`}
                    strokeDashoffset={-offset}
                    transform={`rotate(-90 ${c} ${c})`} />
          );
          offset += seg;
          return arc;
        })}
        {caption && (
          <foreignObject x="0" y="0" width={size} height={size}>
            <div style={{ display: 'flex', alignItems: 'center',
                           justifyContent: 'center', width: '100%', height: '100%',
                           textAlign: 'center', fontSize: 12, lineHeight: 1.2,
                           color: 'var(--der-ink-700)' }}>
              {caption}
            </div>
          </foreignObject>
        )}
      </svg>
      <ul className="ea-donut-legend">
        {slices.filter((s) => s.value > 0).map((s) => (
          <li key={s.label}>
            <span className="ea-donut-swatch"
                  style={{ background: s.color }} />
            <span className="ea-donut-label">{s.label}</span>
          </li>
        ))}
      </ul>
    </div>
  );
}

// ----- Inline status dot ---------------------------------------------

export function Dot({ tone }: { tone: 'success' | 'warning' | 'danger' | 'muted' }): JSX.Element {
  const color = {
    success: 'var(--der-success)',
    warning: 'var(--der-warning)',
    danger: 'var(--der-danger)',
    muted: 'var(--der-ink-300)',
  }[tone];
  return (
    <span style={{
      display: 'inline-block', width: 8, height: 8, borderRadius: '50%',
      background: color, flexShrink: 0,
    }} />
  );
}
