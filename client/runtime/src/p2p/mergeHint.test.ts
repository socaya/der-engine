import { describe, it, expect } from 'vitest';

import { buildMergeHint, logicalKeyFor } from './mergeHint';

describe('logicalKeyFor', () => {
  it('builds EVENT:<uid> for EVENT entity type', () => {
    expect(logicalKeyFor('EVENT', { uid: 'event-abc' })).toBe('EVENT:event-abc');
  });

  it('builds ENROLLMENT:<uid> for ENROLLMENT entity type', () => {
    expect(logicalKeyFor('ENROLLMENT', { uid: 'enrol-xyz' })).toBe('ENROLLMENT:enrol-xyz');
  });

  it('builds TEI:<uid> for a whole-entity TRACKED_ENTITY edit', () => {
    expect(logicalKeyFor('TRACKED_ENTITY', { uid: 'tei-1' })).toBe('TEI:tei-1');
  });

  it('builds TEI:<uid>:<attr> when an attribute is supplied', () => {
    expect(logicalKeyFor('TRACKED_ENTITY', { uid: 'tei-1', attribute: 'addr' }))
      .toBe('TEI:tei-1:addr');
  });

  it('builds AGG:<ds>:<ou>:<period>:<de>:<coc> for AGGREGATE_DATA_VALUE', () => {
    expect(logicalKeyFor('AGGREGATE_DATA_VALUE', {
      aggregate: {
        dataSet: 'ds1', orgUnit: 'ouFac1', period: '202612',
        dataElement: 'dePatients', categoryOptionCombo: 'cocDefault',
      },
    })).toBe('AGG:ds1:ouFac1:202612:dePatients:cocDefault');
  });

  it('throws when the required identifier is missing', () => {
    expect(() => logicalKeyFor('EVENT', {})).toThrow(/EVENT requires uid/);
    expect(() => logicalKeyFor('AGGREGATE_DATA_VALUE', {}))
      .toThrow(/AGGREGATE_DATA_VALUE requires aggregate/);
  });
});

describe('buildMergeHint', () => {
  it('fills clientTimestamp with ISO "now" when the caller omits it', () => {
    const hint = buildMergeHint({
      entityType: 'EVENT',
      identifiers: { uid: 'event-1' },
    });
    expect(hint.logicalKey).toBe('EVENT:event-1');
    expect(hint.clientTimestamp).toMatch(/^\d{4}-\d{2}-\d{2}T/);
  });

  it('accepts a Date instance for clientTimestamp', () => {
    const d = new Date('2026-12-25T10:00:00Z');
    const hint = buildMergeHint({
      entityType: 'ENROLLMENT',
      identifiers: { uid: 'enrol-2' },
      clientTimestamp: d,
    });
    expect(hint.clientTimestamp).toBe('2026-12-25T10:00:00.000Z');
  });

  it('includes numericValue for COMMUTATIVE aggregates', () => {
    const hint = buildMergeHint({
      entityType: 'AGGREGATE_DATA_VALUE',
      identifiers: {
        aggregate: {
          dataSet: 'ds1', orgUnit: 'ouFac1', period: '202612',
          dataElement: 'dePatients', categoryOptionCombo: 'cocDefault',
        },
      },
      clientTimestamp: '2026-12-25T10:00:00Z',
      numericValue: 14,
    });
    expect(hint.numericValue).toBe(14);
    expect(hint.logicalKey).toContain('AGG:');
  });

  it('includes prevRevision for optimistic LWW concurrency', () => {
    const hint = buildMergeHint({
      entityType: 'TRACKED_ENTITY',
      identifiers: { uid: 'tei-1', attribute: 'addr' },
      prevRevision: 7,
    });
    expect(hint.prevRevision).toBe(7);
  });

  it('omits numericValue + prevRevision when not provided', () => {
    const hint = buildMergeHint({
      entityType: 'EVENT',
      identifiers: { uid: 'event-1' },
      clientTimestamp: '2026-12-25T10:00:00Z',
    });
    expect(hint).toEqual({
      logicalKey: 'EVENT:event-1',
      clientTimestamp: '2026-12-25T10:00:00Z',
    });
  });
});
