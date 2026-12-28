import { useEffect, useMemo, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { COMMAND_PALETTE_ENTRIES, type CommandEntry } from '../app/navigation';
import { useFocusTrap } from './useFocusTrap';

export interface CommandPaletteProps {
  readonly open: boolean;
  readonly onClose: () => void;
}

/**
 * Global Quick-Jump Command Palette (⌘K / Ctrl+K).
 *
 * Gives facility administrators one instant search box to reach any screen
 * or setting across DER Server without memorizing which tab holds it.
 */
export function CommandPalette({ open, onClose }: CommandPaletteProps): JSX.Element | null {
  const navigate = useNavigate();
  const [query, setQuery] = useState('');
  const [activeIndex, setActiveIndex] = useState(0);
  const inputRef = useRef<HTMLInputElement | null>(null);
  const dialogRef = useFocusTrap<HTMLDivElement>({ active: open, onClose });

  useEffect(() => {
    if (open) {
      setQuery('');
      setActiveIndex(0);
      window.setTimeout(() => { inputRef.current?.focus(); }, 0);
    }
  }, [open]);

  const matches = useMemo((): readonly CommandEntry[] => {
    const tokens = query.trim().toLowerCase().split(/\s+/).filter(Boolean);
    if (tokens.length === 0) {
      return COMMAND_PALETTE_ENTRIES.filter((e) => e.primary);
    }
    return COMMAND_PALETTE_ENTRIES
      .filter((e) => tokens.every((tok) => e.searchText.includes(tok)))
      .slice(0, 14);
  }, [query]);

  useEffect(() => {
    setActiveIndex(0);
  }, [query]);

  if (!open) return null;

  function select(entry: CommandEntry): void {
    navigate(entry.to);
    onClose();
  }

  return (
    <div
      className="ea-cmdk-overlay"
      role="dialog"
      aria-modal="true"
      aria-label="Quick jump to any screen"
      data-test="command-palette"
      onClick={onClose}
    >
      <div
        ref={dialogRef}
        className="ea-cmdk-dialog"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="ea-cmdk-input-wrap">
          <svg className="ea-cmdk-icon" viewBox="0 0 24 24" aria-hidden="true">
            <circle cx="11" cy="11" r="7" />
            <path d="M20 20l-3.5-3.5" />
          </svg>
          <input
            ref={inputRef}
            type="search"
            className="ea-cmdk-input"
            data-test="command-palette-input"
            placeholder="Jump to any screen, setting, or tool…"
            aria-label="Search DER screens and settings"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === 'ArrowDown') {
                e.preventDefault();
                setActiveIndex((i) => Math.min(matches.length - 1, i + 1));
              } else if (e.key === 'ArrowUp') {
                e.preventDefault();
                setActiveIndex((i) => Math.max(0, i - 1));
              } else if (e.key === 'Enter' && matches[activeIndex]) {
                e.preventDefault();
                select(matches[activeIndex]);
              }
            }}
          />
          <kbd className="ea-cmdk-kbd">Esc</kbd>
        </div>

        <ul className="ea-cmdk-list" role="listbox" data-test="command-palette-list">
          {matches.length === 0 ? (
            <li className="ea-cmdk-empty" data-test="command-palette-empty">
              No screens match &ldquo;{query.trim()}&rdquo;.
            </li>
          ) : (
            matches.map((entry, idx) => {
              const active = idx === activeIndex;
              return (
                <li key={entry.id} role="option" aria-selected={active}>
                  <button
                    type="button"
                    className={'ea-cmdk-item' + (active ? ' ea-cmdk-item--active' : '')}
                    data-test={`command-palette-item-${entry.id}`}
                    onMouseEnter={() => setActiveIndex(idx)}
                    onClick={() => select(entry)}
                  >
                    <span className="ea-cmdk-item-main">
                      <span className="ea-cmdk-item-label">{entry.label}</span>
                      <span className="ea-cmdk-item-desc">{entry.description}</span>
                    </span>
                    <span className="ea-cmdk-item-group">{entry.groupLabel}</span>
                  </button>
                </li>
              );
            })
          )}
        </ul>

        <div className="ea-cmdk-foot">
          <span><kbd>↑</kbd><kbd>↓</kbd> navigate</span>
          <span><kbd>Enter</kbd> open</span>
          <span><kbd>Esc</kbd> close</span>
        </div>
      </div>
    </div>
  );
}
