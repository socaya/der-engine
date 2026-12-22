import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import { Help } from './Help';
import { renderWithProviders } from '../test/renderWithProviders';

describe('Help', () => {
  it('renders the documentation shell with search and the default topic', () => {
    renderWithProviders(<Help />);
    expect(screen.getByTestId('help-root')).toBeInTheDocument();
    expect(screen.getByTestId('help-search')).toBeInTheDocument();
    /* Default-selected topic is "What is DER?" from the Start-here group. */
    expect(screen.getByTestId('help-content-title'))
      .toHaveTextContent(/What is DER/);
  });

  it('switching a topic swaps the content panel', async () => {
    renderWithProviders(<Help />);
    /* Sidebar groups are collapsible — expand the target group
     * before clicking the topic button inside it. */
    await userEvent.click(screen.getByTestId('help-group-toggle-keep-syncing'));
    await userEvent.click(screen.getByTestId('help-topic-offline-mode'));
    expect(screen.getByTestId('help-content-title'))
      .toHaveTextContent(/Working offline/);
    expect(screen.getByTestId('help-content'))
      .toHaveTextContent(/offline queue/i);
  });

  it('group header toggles collapse / expand', async () => {
    renderWithProviders(<Help />);
    /* "Troubleshooting" is one of the default-collapsed groups —
     * its toggle is present but its topics are hidden until clicked. */
    const toggle = screen.getByTestId('help-group-toggle-troubleshooting');
    expect(screen.queryByTestId('help-topic-ts-edge-unreachable')).toBeNull();
    await userEvent.click(toggle);
    expect(screen.getByTestId('help-topic-ts-edge-unreachable'))
      .toBeInTheDocument();
    await userEvent.click(toggle);
    expect(screen.queryByTestId('help-topic-ts-edge-unreachable')).toBeNull();
  });

  it('accordion: opening a group closes the previously open one', async () => {
    renderWithProviders(<Help />);
    /* Overview is open by default; its topics are visible. */
    expect(screen.getByTestId('help-topic-what-is-der'))
      .toBeInTheDocument();
    /* Clicking Troubleshooting should open it AND close Overview. */
    await userEvent.click(
      screen.getByTestId('help-group-toggle-troubleshooting'));
    expect(screen.getByTestId('help-topic-ts-edge-unreachable'))
      .toBeInTheDocument();
    expect(screen.queryByTestId('help-topic-what-is-der')).toBeNull();
  });

  it('filters topics by the search query, showing empty state when nothing matches', async () => {
    renderWithProviders(<Help />);
    const search = screen.getByTestId('help-search');
    await userEvent.type(search, 'backup');
    /* The admin-backups topic matches "backup" keywords. */
    expect(screen.getByTestId('help-topic-admin-backups')).toBeInTheDocument();
    /* Other topics should be hidden from the rail. */
    expect(screen.queryByTestId('help-topic-offline-mode')).toBeNull();
    /* Totally bogus query → empty state. */
    await userEvent.clear(search);
    await userEvent.type(search, 'zzz-no-such-topic');
    expect(screen.getByTestId('help-topics-empty')).toBeInTheDocument();
  });

  it('groups topics into labelled sections', () => {
    renderWithProviders(<Help />);
    expect(screen.getByTestId('help-group-overview')).toBeInTheDocument();
    expect(screen.getByTestId('help-group-field-capture')).toBeInTheDocument();
    expect(screen.getByTestId('help-group-keep-syncing')).toBeInTheDocument();
    expect(screen.getByTestId('help-group-devices-peers')).toBeInTheDocument();
    expect(screen.getByTestId('help-group-server-administration')).toBeInTheDocument();
    expect(screen.getByTestId('help-group-troubleshooting')).toBeInTheDocument();
  });

  it('footer carries the About cross-link and the support mailto', () => {
    renderWithProviders(<Help />);
    expect(screen.getByTestId('help-about-link'))
      .toHaveAttribute('href', '/help/about');
    expect(screen.getByTestId('help-contact-support'))
      .toHaveAttribute('href', 'mailto:support@der.local');
  });
});
