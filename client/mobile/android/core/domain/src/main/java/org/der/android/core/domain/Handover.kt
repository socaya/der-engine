package org.der.android.core.domain

/**
 * Data domain classification for DER handovers and queues, mirroring
 * server `V146__workflow_handover_domain.sql` and Web Client `DataDomain`.
 */
enum class DataDomain(val wireValue: String, val label: String) {
    AGGREGATE("AGGREGATE", "Aggregate"),
    EVENT("EVENT", "Events"),
    TRACKER("TRACKER", "Tracker");

    companion object {
        fun parse(raw: String?): DataDomain = when (raw?.trim()?.uppercase()) {
            "AGGREGATE", "DATASET", "DATA_SET" -> AGGREGATE
            "EVENT", "EVENTS", "WITHOUT_REGISTRATION" -> EVENT
            "TRACKER", "TEI", "ENROLLMENT", "WITH_REGISTRATION" -> TRACKER
            else -> TRACKER
        }

        fun parseOrNull(raw: String?): DataDomain? = when (raw?.trim()?.uppercase()) {
            "AGGREGATE", "DATASET", "DATA_SET" -> AGGREGATE
            "EVENT", "EVENTS", "WITHOUT_REGISTRATION" -> EVENT
            "TRACKER", "TEI", "ENROLLMENT", "WITH_REGISTRATION" -> TRACKER
            else -> null
        }
    }
}

/**
 * One incoming or tracked workflow handover — may originate from the
 * LAN DER Edge Server or directly from a nearby peer over WebRTC DPP/1.
 */
data class HandoverItem(
    val handoverId: String,
    val runId: String,
    val workflowId: String,
    val workflowName: String,
    val dataDomain: DataDomain,
    val fromStepName: String?,
    val toStepName: String?,
    val toRole: String?,
    val toDeviceId: String?,
    val businessKey: String,
    val entityType: String?,
    val entityUid: String?,
    val targetAppKey: String?,
    val targetUrl: String?,
    val state: String,
    val transport: String,
    val note: String?,
    val createdAt: String?,
    val isLocalP2p: Boolean = false,
)

/**
 * Supervisor approval gate awaiting sign-off before central sync.
 */
data class HandoverApprovalItem(
    val runId: String,
    val workflowId: String,
    val workflowName: String,
    val businessKey: String,
    val dataDomain: DataDomain,
    val state: String,
    val updatedAt: String?,
)

/**
 * Unified reactive snapshot of multi-protocol handovers (LAN + P2P Vault).
 */
data class HandoverSnapshot(
    val loading: Boolean = false,
    val online: Boolean = true,
    val connectedPeers: Int = 0,
    val incoming: List<HandoverItem> = emptyList(),
    val tracking: List<HandoverItem> = emptyList(),
    val approvals: List<HandoverApprovalItem> = emptyList(),
    val countsByDomain: Map<DataDomain, Int> = mapOf(
        DataDomain.AGGREGATE to 0,
        DataDomain.EVENT to 0,
        DataDomain.TRACKER to 0,
    ),
    val p2pBufferedCount: Int = 0,
    val error: String? = null,
) {
    val totalIncoming: Int get() = incoming.size

    fun incomingFor(domains: Set<DataDomain>): List<HandoverItem> =
        incoming.filter { it.dataDomain in domains }
}
