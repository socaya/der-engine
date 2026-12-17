import { useEffect, useId, useRef, useState } from 'react';
import mermaid from 'mermaid';

/**
 * Mermaid diagram renderer themed to the DER brand palette. Matches
 * the convention used by {@code @docusaurus/theme-mermaid} so every
 * DER documentation diagram follows the same vocabulary — flowchart,
 * stateDiagram-v2, sequenceDiagram — without bringing Docusaurus in.
 *
 * Mermaid's theme variables are configured once at module load so
 * repeat renders don't thrash. Each instance renders into its own
 * {@code data-test="der-mermaid"} wrapper and uses a unique element
 * id so Mermaid's internal SVG cache picks it up.
 */
let configured = false;
function ensureConfigured(): void {
  if (configured) return;
  configured = true;
  mermaid.initialize({
    startOnLoad: false,
    securityLevel: 'strict',
    theme: 'base',
    themeVariables: {
      /* DER brand tokens — primary navy, soft wash accents, muted
       * ink scale. Keeps the diagrams visually continuous with the
       * rest of the Help page. */
      fontFamily: 'Inter, -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, "Helvetica Neue", Arial, sans-serif',
      fontSize: '13px',
      primaryColor: '#f0f6fd',
      primaryBorderColor: '#2c6693',
      primaryTextColor: '#111d2e',
      secondaryColor: '#ffffff',
      secondaryBorderColor: '#52627a',
      secondaryTextColor: '#334561',
      tertiaryColor: '#edf1f7',
      tertiaryBorderColor: '#8b9ab0',
      lineColor: '#52627a',
      textColor: '#111d2e',
      noteBkgColor: '#fef8eb',
      noteBorderColor: '#8f5708',
    },
    flowchart: {
      htmlLabels: true,
      curve: 'basis',
      nodeSpacing: 50,
      rankSpacing: 95,
      padding: 18,
      diagramPadding: 16,
      useMaxWidth: true,
    },
    sequence: {
      diagramMarginX: 20,
      diagramMarginY: 18,
      boxMargin: 12,
      noteMargin: 12,
      messageMargin: 30,
    },
    state: { nodeSpacing: 40, rankSpacing: 60 },
  });
}

export interface MermaidProps {
  readonly chart: string;
  readonly ariaLabel?: string;
}

export function Mermaid({ chart, ariaLabel }: MermaidProps): JSX.Element {
  const [svg, setSvg] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const containerRef = useRef<HTMLDivElement | null>(null);
  const id = useId().replace(/[^a-zA-Z0-9-]/g, '-');

  useEffect(() => {
    let cancelled = false;
    ensureConfigured();
    mermaid.render(`m-${id}`, chart)
      .then((res) => {
        if (!cancelled) {
          setSvg(res.svg);
          setError(null);
        }
      })
      .catch((e: unknown) => {
        if (!cancelled) {
          setError(e instanceof Error ? e.message : String(e));
          setSvg(null);
        }
      });
    return () => { cancelled = true; };
  }, [chart, id]);

  if (error) {
    return (
      <div className="der-mermaid der-mermaid--error"
           data-test="der-mermaid-error"
           role="img" aria-label={ariaLabel ?? 'Mermaid diagram'}
           style={{
             padding: 12, border: '1px solid var(--der-danger-ink)',
             background: 'var(--der-danger-soft)', fontSize: 12,
             color: 'var(--der-danger-ink)',
           }}>
        Diagram render failed: {error}
      </div>
    );
  }

  return (
    <div className="der-mermaid"
         data-test="der-mermaid"
         ref={containerRef}
         role="img"
         aria-label={ariaLabel ?? 'Mermaid diagram'}
         style={{
           display: 'flex', justifyContent: 'center',
           width: '100%', overflow: 'auto',
         }}
         dangerouslySetInnerHTML={svg ? { __html: svg } : undefined} />
  );
}
