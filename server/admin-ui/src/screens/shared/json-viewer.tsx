import { useState } from 'react';

/**
 * Syntax-coloured collapsible JSON tree with a copy-to-clipboard button.
 * Used wherever the admin UI shows a raw JSON payload (journal drawer,
 * drift inspector, API probe results, ...).
 *
 * Extracted from screens/shared.tsx during Phase 6 decomposition.
 */

// ────────────────────────────────────────────────────────────────────
// JsonViewer — syntax-coloured collapsible JSON tree with copy button
// ────────────────────────────────────────────────────────────────────

export function JsonViewer({ value, maxDepth = 2, label }: {
  value: unknown;
  maxDepth?: number;
  label?: string;
}): JSX.Element {
  const [copied, setCopied] = useState<boolean>(false);
  async function copy(): Promise<void> {
    try {
      await navigator.clipboard.writeText(JSON.stringify(value, null, 2));
      setCopied(true);
      window.setTimeout(() => setCopied(false), 1500);
    } catch { /* ignore */ }
  }
  return (
    <div className="ea-json-viewer"
         style={{
           border: '1px solid var(--der-border-subtle)',
           background: 'var(--der-raised)',
         }}>
      <div style={{
        display: 'flex', alignItems: 'center', justifyContent: 'space-between',
        padding: '8px 12px', borderBottom: '1px solid var(--der-border-subtle)',
        fontSize: 'var(--fs-xs)', textTransform: 'uppercase', letterSpacing: '0.03em',
        color: 'var(--der-ink-500)', fontWeight: 600,
      }}>
        <span>{label ?? 'JSON'}</span>
        <button type="button" className="ea-link-btn"
                data-test="json-copy"
                onClick={() => { copy().catch(() => undefined); }}>
          {copied ? 'Copied ✓' : 'Copy'}
        </button>
      </div>
      <pre style={{
        margin: 0, padding: 14, fontFamily: 'var(--der-font-mono, ui-monospace, Menlo, monospace)',
        fontSize: 'var(--fs-xs)', lineHeight: 1.55, maxHeight: 380, overflow: 'auto',
        color: 'var(--der-ink-900)', whiteSpace: 'pre',
        background: 'white',
      }}>
        <JsonNode value={value} depth={0} maxDepth={maxDepth} path="$" />
      </pre>
    </div>
  );
}

function JsonNode({ value, depth, maxDepth, path }: {
  value: unknown; depth: number; maxDepth: number; path: string;
}): JSX.Element {
  const [open, setOpen] = useState<boolean>(depth < maxDepth);
  const indent = '  '.repeat(depth);
  if (value === null) {
    return <span style={{ color: '#999' }}>null</span>;
  }
  if (typeof value === 'string') {
    return <span style={{ color: '#047857' }}>&quot;{value}&quot;</span>;
  }
  if (typeof value === 'number') {
    return <span style={{ color: '#b45309' }}>{String(value)}</span>;
  }
  if (typeof value === 'boolean') {
    return <span style={{ color: '#7c3aed' }}>{String(value)}</span>;
  }
  if (Array.isArray(value)) {
    if (value.length === 0) return <span style={{ color: '#999' }}>[]</span>;
    return (
      <>
        <button type="button"
                onClick={() => setOpen(!open)}
                aria-expanded={open}
                aria-label={open ? 'Collapse array' : 'Expand array'}
                data-test={`json-toggle-${path}`}
                style={{ cursor: 'pointer', color: 'var(--der-ink-500)',
                  background: 'transparent', border: 0, padding: 0,
                  font: 'inherit' }}>
          {open ? '▼' : '▶'} [{value.length}]
        </button>
        {open && (
          <>
            {value.map((v, i) => (
              <div key={i} style={{ paddingLeft: 14 }}>
                {indent}  <span style={{ color: '#64748b' }}>{i}:</span>{' '}
                <JsonNode value={v} depth={depth + 1} maxDepth={maxDepth}
                          path={`${path}[${i}]`} />
              </div>
            ))}
            <div>{indent}]</div>
          </>
        )}
      </>
    );
  }
  if (typeof value === 'object') {
    const entries = Object.entries(value as Record<string, unknown>);
    if (entries.length === 0) return <span style={{ color: '#999' }}>{'{}'}</span>;
    return (
      <>
        <button type="button"
                onClick={() => setOpen(!open)}
                aria-expanded={open}
                aria-label={open ? 'Collapse object' : 'Expand object'}
                data-test={`json-toggle-${path}`}
                style={{ cursor: 'pointer', color: 'var(--der-ink-500)',
                  background: 'transparent', border: 0, padding: 0,
                  font: 'inherit' }}>
          {open ? '▼' : '▶'} {`{${entries.length}}`}
        </button>
        {open && (
          <>
            {entries.map(([k, v]) => (
              <div key={k} style={{ paddingLeft: 14 }}>
                {indent}  <span style={{ color: '#1d4ed8' }}>&quot;{k}&quot;</span>:{' '}
                <JsonNode value={v} depth={depth + 1} maxDepth={maxDepth}
                          path={`${path}.${k}`} />
              </div>
            ))}
            <div>{indent}{'}'}</div>
          </>
        )}
      </>
    );
  }
  return <span>{String(value)}</span>;
}

