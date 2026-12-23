import { useEffect, useRef, useState } from 'react';

/**
 * drawio viewer wrapper for DER documentation diagrams. Renders a
 * diagram given its drawio XML. The viewer-static.min.js script is
 * vendored under /vendor/drawio/ so the client stays offline-first.
 *
 * Diagrams are authored in the Makerere palette (navy #002147,
 * gold #FFCC00, soft paper #f5f6f8) so the same XML can be opened
 * in drawio desktop to drive presentation slides.
 *
 * Loading contract — the viewer's own last line calls
 * `GraphViewer.processElements()` at the end of its IIFE, which
 * auto-scans every {@code .mxgraph} div in the document and
 * renders it. That races with React's useEffect when the viewer
 * finishes loading AFTER the first <Diagram/> mounted: the scan
 * renders the diagram, then our explicit
 * {@code createViewerForElement} call renders a second SVG on top.
 * We suppress the auto-scan by stubbing {@code window.onDrawioViewerLoad}
 * BEFORE the script tag is appended, which is the sanctioned opt-out
 * (viewer source: {@code if(null!=window.onDrawioViewerLoad) …else processElements()}).
 */

interface DrawioWindow {
  GraphViewer?: {
    createViewerForElement: (element: Element, callback?: (viewer: unknown) => void) => void;
  };
  onDrawioViewerLoad?: () => void;
}

let viewerScriptLoaded: Promise<void> | null = null;

function loadViewerScript(): Promise<void> {
  if (viewerScriptLoaded) return viewerScriptLoaded;
  viewerScriptLoaded = new Promise<void>((resolve, reject) => {
    if (typeof window === 'undefined') {
      resolve();
      return;
    }
    const w = window as unknown as DrawioWindow;
    if (w.GraphViewer) {
      resolve();
      return;
    }
    /* Opt out of the viewer's auto-scan so <Diagram/> instances
     * control rendering themselves. Must be set before the script
     * tag's inline IIFE runs. */
    w.onDrawioViewerLoad = (): void => undefined;

    const script = document.createElement('script');
    script.src = '/vendor/drawio/viewer-static.min.js';
    script.async = true;
    script.onload = () => resolve();
    script.onerror = () => reject(new Error('drawio viewer failed to load'));
    document.head.appendChild(script);
  });
  return viewerScriptLoaded;
}

export interface DiagramProps {
  readonly xml: string;
  readonly ariaLabel?: string;
  readonly height?: number;
}

export function Diagram({ xml, ariaLabel, height }: DiagramProps): JSX.Element {
  const hostRef = useRef<HTMLDivElement | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    const host = hostRef.current;
    if (!host) return;

    host.innerHTML = '';
    const mount = document.createElement('div');
    mount.className = 'mxgraph';
    /* Flex child → needs an explicit width; mxGraph reads the
     * container's width at init time and bails to width:0 content
     * otherwise (host is flex to centre horizontally). */
    mount.style.width = '100%';
    mount.style.maxWidth = '100%';
    mount.style.background = 'transparent';
    mount.setAttribute('data-mxgraph', JSON.stringify({
      xml,
      highlight: '#2c6693',
      toolbar: '',
      lightbox: false,
      nav: false,
      resize: true,
      fit: true,
      edit: null,
    }));
    host.appendChild(mount);

    loadViewerScript()
      .then(() => {
        if (cancelled) return;
        const w = window as unknown as DrawioWindow;
        if (!w.GraphViewer) {
          setError('drawio viewer not available');
          return;
        }
        try {
          w.GraphViewer.createViewerForElement(mount);
          setError(null);
        } catch (e: unknown) {
          setError(e instanceof Error ? e.message : String(e));
        }
      })
      .catch((e: unknown) => {
        if (!cancelled) setError(e instanceof Error ? e.message : String(e));
      });

    return () => { cancelled = true; };
  }, [xml]);

  if (error) {
    return (
      <div className="der-diagram der-diagram--error"
           data-test="der-diagram-error"
           role="img" aria-label={ariaLabel ?? 'drawio diagram'}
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
    <div className="der-diagram"
         data-test="der-diagram"
         ref={hostRef}
         role="img"
         aria-label={ariaLabel ?? 'drawio diagram'}
         style={{
           display: 'flex', justifyContent: 'center',
           width: '100%', overflow: 'auto',
           minHeight: height ?? 180,
         }} />
  );
}
