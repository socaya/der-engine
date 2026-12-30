package org.der.android.core.p2p

import kotlinx.serialization.Serializable

/**
 * Wire shape for `resource="workflow" action="run-advance"` DPP frames.
 * Kotlin mirror of the TypeScript `RunAdvancePayload` in
 * `client/runtime/src/p2p/workflowHandoff.ts`. Keep in lockstep -- any
 * field added here must also land on the PWA side so inter-platform
 * handoff keeps working.
 *
 * ADR-0042 Phase D adds the optional [mergeHint] field so the
 * receiver's edge server can classify the contribution without
 * re-deriving the logical key.
 */
@Serializable
data class RunAdvancePayload(
    val runId: String,
    val workflowId: String,
    val completedStep: String,
    val nextStep: String? = null,
    val nextOwner: String? = null,
    val contribution: String? = null,
    val businessKey: String,
    /** Data domain classification: AGGREGATE, EVENT, or TRACKER. */
    val dataDomain: String? = null,
    /** Optional target app / entity deep-link metadata for cross-device handoff. */
    val targetAppKey: String? = null,
    val targetEntityUid: String? = null,
    val workflowName: String? = null,
    /** Full run state for cold-receiver catch-up (first time seeing this run). */
    val runSnapshot: String? = null,
    /** ADR-0042 Phase D -- optional merge-dispatcher hint. */
    val mergeHint: MergeHint? = null,
)

/**
 * Kotlin mirror of `client/runtime/src/p2p/mergeHint.ts`. The server
 * `MergeDispatcher` consumes this to classify incoming peer operations
 * into LWW / COMMUTATIVE / MANUAL. Pre-ADR-0042 receivers tolerate
 * absence (fall through to MANUAL).
 */
@Serializable
data class MergeHint(
    val logicalKey: String,
    val clientTimestamp: String,
    val numericValue: Double? = null,
    val prevRevision: Int? = null,
)
