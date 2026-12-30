package org.der.android.core.sync

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.der.android.core.data.device.DeviceIdentity
import org.der.android.core.data.network.DerApi
import org.der.android.core.data.network.HandoverApprovalItemDto
import org.der.android.core.data.network.HandoverItemDto
import org.der.android.core.data.network.HandoverReviewDto
import org.der.android.core.data.network.ManualHandoverRequestDto
import org.der.android.core.data.network.P2pHandoverReceiveDto
import org.der.android.core.domain.DataDomain
import org.der.android.core.domain.HandoverApprovalItem
import org.der.android.core.domain.HandoverItem
import org.der.android.core.domain.HandoverSnapshot
import org.der.android.core.p2p.DppFrame
import org.der.android.core.p2p.DppFrameType
import org.der.android.core.p2p.PeerMesh
import org.der.android.core.p2p.RunAdvancePayload
import timber.log.Timber
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Multi-protocol handover coordinator for Android:
 *   1. LAN HTTP (`/edge-api/v1/handovers/incoming`, `/tracking`, `/approvals`)
 *   2. WebRTC DPP/1 P2P Mesh (receives `workflow:run-advance` frames into a
 *      local persistent offline vault even when the DER server is unreachable)
 *   3. Automatic reconciliation: whenever LAN connectivity returns, buffered
 *      P2P handovers are uploaded to `/edge-api/v1/handovers/p2p-receive`
 *      and merged cleanly with server state.
 */
@Singleton
class HandoverRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val api: DerApi,
    private val identity: DeviceIdentity,
    private val mesh: PeerMesh,
    private val healthProbe: EdgeHealthProbe,
    private val json: Json,
) {
    @Serializable
    private data class StoredP2pHandover(
        val handoverId: String,
        val runId: String,
        val workflowId: String,
        val workflowName: String,
        val dataDomain: String,
        val fromStepName: String? = null,
        val toStepName: String? = null,
        val toDeviceId: String? = null,
        val fromDeviceId: String? = null,
        val businessKey: String,
        val entityUid: String? = null,
        val targetAppKey: String? = null,
        val note: String? = null,
        val createdAt: String,
    )

    private val prefs by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val vaultLock = Any()

    private val _snapshot = MutableStateFlow(HandoverSnapshot())
    val snapshot: StateFlow<HandoverSnapshot> = _snapshot.asStateFlow()

    private var lastServerIncoming: List<HandoverItem> = emptyList()
    private var lastServerTracking: List<HandoverItem> = emptyList()
    private var lastServerApprovals: List<HandoverApprovalItem> = emptyList()

    init {
        publishMerged(loading = false, error = null)
        // Track peer count live for transport indicators.
        scope.launch {
            mesh.peers.collect { peers ->
                val active = peers.count { it.reachable }
                _snapshot.update { it.copy(connectedPeers = active) }
            }
        }
        // Track LAN edge reachability and auto-reconcile P2P vault on reconnect.
        scope.launch {
            var wasOnline = false
            healthProbe.state.collect { h ->
                val online = if (h.lastProbeAt == 0L) true else h.reachable
                _snapshot.update { it.copy(online = online) }
                if (online && !wasOnline && loadVault().isNotEmpty()) {
                    reconcileP2pToServer()
                    refresh()
                }
                wasOnline = online
            }
        }
    }

    /**
     * Record an inbound P2P `workflow:run-advance` frame into the local
     * persistent offline vault so it is immediately visible in the UI
     * regardless of LAN reachability.
     */
    fun recordIncomingP2pFrame(payload: RunAdvancePayload, fromDevice: String?) {
        val domain = DataDomain.parseOrNull(payload.dataDomain)
            ?: inferDomainFromAppKey(payload.targetAppKey)
            ?: DataDomain.TRACKER
        val entry = StoredP2pHandover(
            handoverId = "p2p-${UUID.randomUUID().toString().take(8)}",
            runId = payload.runId,
            workflowId = payload.workflowId,
            workflowName = payload.workflowName?.takeIf { it.isNotBlank() } ?: payload.workflowId,
            dataDomain = domain.wireValue,
            fromStepName = payload.completedStep,
            toStepName = payload.nextStep ?: "Next step",
            toDeviceId = payload.nextOwner,
            fromDeviceId = fromDevice,
            businessKey = payload.businessKey,
            entityUid = payload.targetEntityUid,
            targetAppKey = payload.targetAppKey,
            note = fromDevice?.let { "Received over P2P mesh from ${it.take(8)}" },
            createdAt = Instant.now().toString(),
        )
        synchronized(vaultLock) {
            val current = loadVaultLocked().toMutableList()
            val duplicate = current.any {
                it.runId == entry.runId &&
                    it.toStepName == entry.toStepName &&
                    it.businessKey == entry.businessKey
            }
            if (!duplicate) {
                current.add(0, entry)
                saveVaultLocked(current.take(MAX_VAULT_ITEMS))
            }
        }
        publishMerged(loading = _snapshot.value.loading, error = null)
        // Best-effort immediate server reconciliation if LAN is up.
        if (_snapshot.value.online) {
            scope.launch {
                if (reconcileP2pToServer() > 0) {
                    refresh()
                }
            }
        }
    }

    /**
     * Refresh incoming, tracking, and approval lists from the DER Server,
     * reconciling any locally buffered P2P handovers first.
     */
    suspend fun refresh() {
        _snapshot.update { it.copy(loading = true, error = null) }
        reconcileP2pToServer()
        val deviceId = runCatching { identity.deviceId().toString() }.getOrNull()
        val incomingRes = runCatching { api.incomingHandovers(deviceId = deviceId) }
        val trackingRes = runCatching { api.trackingHandovers() }
        val approvalsRes = runCatching { api.handoverApprovals() }

        val incResp = incomingRes.getOrNull()
        if (incResp != null && incResp.isSuccessful) {
            lastServerIncoming = incResp.body()?.items.orEmpty().map { it.toDomain() }
            trackingRes.getOrNull()?.takeIf { it.isSuccessful }?.body()?.items?.let { list ->
                lastServerTracking = list.map { it.toDomain() }
            }
            approvalsRes.getOrNull()?.takeIf { it.isSuccessful }?.body()?.items?.let { list ->
                lastServerApprovals = list.map { it.toDomain() }
            }
            _snapshot.update { it.copy(online = true) }
            publishMerged(loading = false, error = null)
        } else {
            val err = incomingRes.exceptionOrNull()?.message
                ?: incResp?.let { "Edge HTTP ${it.code()}" }
                ?: "Edge unreachable — showing P2P vault"
            val offline = incomingRes.isFailure
            _snapshot.update { it.copy(online = !offline) }
            publishMerged(loading = false, error = if (offline) null else err)
        }
    }

    suspend fun markOpened(handoverId: String) {
        if (handoverId.startsWith("p2p-")) {
            synchronized(vaultLock) {
                val filtered = loadVaultLocked().filterNot { it.handoverId == handoverId }
                saveVaultLocked(filtered)
            }
            publishMerged(loading = false, error = null)
            return
        }
        runCatching { api.openHandover(handoverId) }
            .onFailure { Timber.w(it, "markOpened failed for %s", handoverId) }
        lastServerIncoming = lastServerIncoming.map { item ->
            if (item.handoverId == handoverId) item.copy(state = "OPENED") else item
        }
        publishMerged(loading = false, error = null)
    }

    suspend fun approveRun(runId: String, comment: String? = null): Result<Unit> {
        return runCatching {
            val resp = api.approveHandoverRun(runId, HandoverReviewDto(comment = comment))
            if (!resp.isSuccessful) error("Approve failed (HTTP ${resp.code()})")
            refresh()
        }
    }

    suspend fun rejectRun(runId: String, reason: String? = null): Result<Unit> {
        return runCatching {
            val resp = api.rejectHandoverRun(runId, HandoverReviewDto(reason = reason))
            if (!resp.isSuccessful) error("Reject failed (HTTP ${resp.code()})")
            refresh()
        }
    }

    /**
     * Send an explicit handover across BOTH LAN HTTP and P2P WebRTC DPP/1
     * (when [toDeviceId] is known) so the downstream operator receives it
     * even in LAN-outage conditions.
     */
    suspend fun sendHandover(
        workflowId: String?,
        runId: String?,
        businessKey: String,
        dataDomain: DataDomain,
        toRole: String? = null,
        toDeviceId: String? = null,
        entityUid: String? = null,
        targetAppKey: String? = null,
        note: String? = null,
    ): Result<Unit> {
        val lanResult = runCatching {
            val resp = api.sendManualHandover(
                ManualHandoverRequestDto(
                    workflowId = workflowId,
                    runId = runId,
                    businessKey = businessKey,
                    subjectLabel = businessKey,
                    toDeviceId = toDeviceId,
                    toRole = toRole,
                    targetAppKey = targetAppKey,
                    dataDomain = dataDomain.wireValue,
                    transport = "LAN",
                    note = note,
                ),
            )
            if (!resp.isSuccessful) error("Handover HTTP ${resp.code()}")
        }
        // Best-effort P2P mesh push whenever a target peer device is specified.
        var p2pSent = false
        if (!toDeviceId.isNullOrBlank()) {
            runCatching {
                val payload = RunAdvancePayload(
                    runId = runId ?: "manual-${UUID.randomUUID().toString().take(8)}",
                    workflowId = workflowId ?: "manual",
                    completedStep = "manual-handover",
                    nextStep = toRole ?: "next-step",
                    nextOwner = toDeviceId,
                    businessKey = businessKey,
                    dataDomain = dataDomain.wireValue,
                    targetAppKey = targetAppKey,
                    targetEntityUid = entityUid,
                )
                val frame = DppFrame(
                    type = DppFrameType.DATA,
                    resource = "workflow",
                    action = "run-advance",
                    id = "${payload.runId}:${payload.completedStep}",
                    from = identity.deviceId().toString(),
                    to = toDeviceId,
                    route = toDeviceId,
                    payload = json.encodeToJsonElement(RunAdvancePayload.serializer(), payload),
                )
                mesh.send(frame)
                p2pSent = true
            }.onFailure { Timber.w(it, "P2P handover send failed") }
        }
        if (lanResult.isSuccess) {
            refresh()
            return Result.success(Unit)
        }
        return if (p2pSent) Result.success(Unit) else lanResult
    }

    /**
     * Reconcile locally buffered P2P handovers to the DER Server once LAN
     * connectivity is available.
     */
    suspend fun reconcileP2pToServer(): Int {
        val buffered = loadVault()
        if (buffered.isEmpty()) return 0
        val syncedIds = mutableSetOf<String>()
        for (item in buffered) {
            val ok = runCatching {
                val resp = api.receiveP2pHandover(
                    P2pHandoverReceiveDto(
                        workflowId = item.workflowId,
                        runId = item.runId.takeIf { it.isUuid() },
                        businessKey = item.businessKey,
                        subjectLabel = item.businessKey,
                        toDeviceId = item.toDeviceId?.takeIf { it.isUuid() },
                        targetAppKey = item.targetAppKey,
                        dataDomain = item.dataDomain,
                        transport = "P2P",
                        note = item.note,
                    ),
                )
                resp.isSuccessful
            }.getOrDefault(false)
            if (ok) syncedIds.add(item.handoverId)
        }
        if (syncedIds.isNotEmpty()) {
            synchronized(vaultLock) {
                val remaining = loadVaultLocked().filterNot { it.handoverId in syncedIds }
                saveVaultLocked(remaining)
            }
            publishMerged(loading = _snapshot.value.loading, error = _snapshot.value.error)
        }
        return syncedIds.size
    }

    private fun publishMerged(loading: Boolean, error: String?) {
        val p2pItems = loadVault().map { it.toDomain() }
        val serverKeys = lastServerIncoming.map { "${it.runId}:${it.businessKey}" }.toSet()
        val dedupedP2p = p2pItems.filterNot { "${it.runId}:${it.businessKey}" in serverKeys }
        val mergedIncoming = dedupedP2p + lastServerIncoming
        val counts = mutableMapOf(
            DataDomain.AGGREGATE to 0,
            DataDomain.EVENT to 0,
            DataDomain.TRACKER to 0,
        )
        for (item in mergedIncoming) {
            counts[item.dataDomain] = (counts[item.dataDomain] ?: 0) + 1
        }
        _snapshot.update { current ->
            current.copy(
                loading = loading,
                incoming = mergedIncoming,
                tracking = lastServerTracking,
                approvals = lastServerApprovals,
                countsByDomain = counts,
                p2pBufferedCount = p2pItems.size,
                error = error,
            )
        }
    }

    private fun loadVault(): List<StoredP2pHandover> = synchronized(vaultLock) { loadVaultLocked() }

    private fun loadVaultLocked(): List<StoredP2pHandover> {
        val raw = prefs.getString(KEY_VAULT, null) ?: return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(StoredP2pHandover.serializer()), raw)
        }.getOrDefault(emptyList())
    }

    private fun saveVaultLocked(items: List<StoredP2pHandover>) {
        val encoded = json.encodeToString(ListSerializer(StoredP2pHandover.serializer()), items)
        prefs.edit().putString(KEY_VAULT, encoded).apply()
    }

    private fun StoredP2pHandover.toDomain(): HandoverItem = HandoverItem(
        handoverId = handoverId,
        runId = runId,
        workflowId = workflowId,
        workflowName = workflowName,
        dataDomain = DataDomain.parse(dataDomain),
        fromStepName = fromStepName,
        toStepName = toStepName,
        toRole = null,
        toDeviceId = toDeviceId,
        businessKey = businessKey,
        entityType = null,
        entityUid = entityUid,
        targetAppKey = targetAppKey,
        targetUrl = null,
        state = "PENDING",
        transport = "P2P",
        note = note,
        createdAt = createdAt,
        isLocalP2p = true,
    )

    private fun HandoverItemDto.toDomain(): HandoverItem = HandoverItem(
        handoverId = handoverId,
        runId = runId,
        workflowId = workflowId,
        workflowName = workflowName?.takeIf { it.isNotBlank() } ?: workflowId,
        dataDomain = DataDomain.parseOrNull(dataDomain)
            ?: inferDomainFromAppKey(targetAppKey)
            ?: DataDomain.TRACKER,
        fromStepName = null,
        toStepName = stepName,
        toRole = toRole,
        toDeviceId = toDeviceId,
        businessKey = subjectLabel?.takeIf { it.isNotBlank() } ?: businessKey ?: runId.take(8),
        entityType = null,
        entityUid = extractEntityUid(deepLinkUrl),
        targetAppKey = targetAppKey,
        targetUrl = deepLinkUrl,
        state = status ?: "PENDING",
        transport = transport ?: "LAN",
        note = note,
        createdAt = createdAt,
        isLocalP2p = false,
    )

    private fun extractEntityUid(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val match = Regex("(?:dataSetId|programId|enrollmentId|teiId)=([^&]+)").find(url)
        return match?.groupValues?.getOrNull(1)
    }

    private fun String.isUuid(): Boolean =
        runCatching { UUID.fromString(this); true }.getOrDefault(false)

    private fun HandoverApprovalItemDto.toDomain(): HandoverApprovalItem = HandoverApprovalItem(
        runId = runId,
        workflowId = workflowId,
        workflowName = workflowName?.takeIf { it.isNotBlank() } ?: workflowId,
        businessKey = businessKey ?: runId.take(8),
        dataDomain = DataDomain.parse(dataDomain),
        state = state ?: "AWAITING",
        updatedAt = updatedAt,
    )

    private fun inferDomainFromAppKey(appKey: String?): DataDomain? = when (appKey?.lowercase()) {
        "data-entry", "aggregate-data-entry", "dhis-web-aggregate-data-entry" -> DataDomain.AGGREGATE
        "capture", "event-capture", "eregisters", "adex-flow" -> DataDomain.EVENT
        "tracker", "mu-hiv-tracker", "tracker-capture" -> DataDomain.TRACKER
        else -> null
    }

    companion object {
        private const val PREFS_NAME = "der_handover_vault"
        private const val KEY_VAULT = "p2p_buffered_handovers"
        private const val MAX_VAULT_ITEMS = 64
    }
}
