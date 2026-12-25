/**
 * ADR-0042 Phase D -- client-side {@code mergeHint} builder.
 *
 * Constructs the envelope the server's {@code MergeDispatcher}
 * consumes to classify an incoming peer operation (LWW displacement,
 * COMMUTATIVE fold, or MANUAL fallback). The server is authoritative
 * on class assignment; the client supplies the key material so the
 * dispatcher can look up the right head row.
 *
 * Shape per ADR-0042:
 *   { logicalKey:       "<entityType>:<stable identifier>",
 *     clientTimestamp:  "<ISO-8601 at the device's authoring time>",
 *     numericValue?:    <number, for COMMUTATIVE aggregates>,
 *     prevRevision?:    <integer, for optimistic concurrency on LWW> }
 *
 * The device MUST pass its local write time for clientTimestamp, not
 * the carrier delivery time. LWW tie-break uses clientTimestamp +
 * operationId (handled server-side); this builder makes sure the
 * timestamp is present.
 */

export interface MergeHint {
  readonly logicalKey: string;
  readonly clientTimestamp: string;
  readonly numericValue?: number;
  readonly prevRevision?: number;
}

/** Entity-type ids known to carry mergeHints end-to-end. Matches the
 *  server-side {@code OperationJournalEntry.EntityType} names. */
export type HintedEntityType =
  | 'EVENT'
  | 'ENROLLMENT'
  | 'TRACKED_ENTITY'
  | 'AGGREGATE_DATA_VALUE';

export interface AggregateCoordinate {
  readonly dataSet: string;
  readonly orgUnit: string;
  readonly period: string;
  readonly dataElement: string;
  readonly categoryOptionCombo: string;
}

/** Construct the logicalKey for an entity. Keys are stable across
 *  carriers so the server's logical_head / commutative_head tables
 *  find the right row regardless of which device delivered the write. */
export function logicalKeyFor(
  entityType: HintedEntityType,
  identifiers: { readonly uid?: string;
                 readonly attribute?: string;
                 readonly aggregate?: AggregateCoordinate },
): string {
  switch (entityType) {
    case 'EVENT':
      return `EVENT:${must(identifiers.uid, 'EVENT requires uid')}`;
    case 'ENROLLMENT':
      return `ENROLLMENT:${must(identifiers.uid, 'ENROLLMENT requires uid')}`;
    case 'TRACKED_ENTITY': {
      const tei = must(identifiers.uid, 'TRACKED_ENTITY requires uid');
      // Attribute-level logical key when we're hinting a specific
      // attribute field; whole-TEI edits key on the TEI uid alone.
      return identifiers.attribute
        ? `TEI:${tei}:${identifiers.attribute}`
        : `TEI:${tei}`;
    }
    case 'AGGREGATE_DATA_VALUE': {
      const agg = must(identifiers.aggregate, 'AGGREGATE_DATA_VALUE requires aggregate coordinate');
      return `AGG:${agg.dataSet}:${agg.orgUnit}:${agg.period}:${agg.dataElement}:${agg.categoryOptionCombo}`;
    }
    default:
      // Exhaustiveness check; TypeScript catches new HintedEntityType values.
      throw new Error(`unknown entity type: ${String(entityType)}`);
  }
}

/** Build a MergeHint. {@code clientTimestamp} defaults to "now" at the
 *  device's local clock -- pass an explicit value when replaying from
 *  a pre-existing operation record. */
export function buildMergeHint(opts: {
  readonly entityType: HintedEntityType;
  readonly identifiers: { uid?: string; attribute?: string;
                           aggregate?: AggregateCoordinate };
  readonly clientTimestamp?: string | Date;
  readonly numericValue?: number;
  readonly prevRevision?: number;
}): MergeHint {
  const ts = opts.clientTimestamp
    ? (opts.clientTimestamp instanceof Date
        ? opts.clientTimestamp.toISOString()
        : opts.clientTimestamp)
    : new Date().toISOString();
  const hint: MergeHint = {
    logicalKey: logicalKeyFor(opts.entityType, opts.identifiers),
    clientTimestamp: ts,
    ...(opts.numericValue !== undefined ? { numericValue: opts.numericValue } : {}),
    ...(opts.prevRevision !== undefined ? { prevRevision: opts.prevRevision } : {}),
  };
  return hint;
}

function must<T>(value: T | undefined | null, message: string): T {
  if (value === undefined || value === null) {
    throw new Error(message);
  }
  return value;
}
