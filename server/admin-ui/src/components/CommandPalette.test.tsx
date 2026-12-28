import { fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { describe, expect, it, vi } from 'vitest';
import { CommandPalette } from './CommandPalette';

describe('CommandPalette', () => {
  it('renders nothing when closed', () => {
    render(
      <MemoryRouter>
        <CommandPalette open={false} onClose={vi.fn()} />
      </MemoryRouter>,
    );
    expect(screen.queryByTestId('command-palette')).toBeNull();
  });

  it('filters primary and contextual screens by keyword and closes on select', () => {
    const onClose = vi.fn();
    render(
      <MemoryRouter>
        <CommandPalette open onClose={onClose} />
      </MemoryRouter>,
    );
    const input = screen.getByTestId('command-palette-input');
    fireEvent.change(input, { target: { value: 'backup' } });
    expect(screen.getByText('Backups')).toBeInTheDocument();
    expect(screen.getByText('Restore backup')).toBeInTheDocument();

    fireEvent.keyDown(input, { key: 'Enter' });
    expect(onClose).toHaveBeenCalledTimes(1);
  });

  it('shows empty state when no screen matches', () => {
    render(
      <MemoryRouter>
        <CommandPalette open onClose={vi.fn()} />
      </MemoryRouter>,
    );
    const input = screen.getByTestId('command-palette-input');
    fireEvent.change(input, { target: { value: 'zzzz-unknown-tool' } });
    expect(screen.getByTestId('command-palette-empty')).toBeInTheDocument();
  });
});
