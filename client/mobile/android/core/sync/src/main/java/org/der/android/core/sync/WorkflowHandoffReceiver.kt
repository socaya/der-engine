package org.der.android.core.sync

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import org.der.android.core.data.device.DeviceIdentity
import org.der.android.core.data.network.ContributeStepRequestDto
import org.der.android.core.data.network.DerApi
import org.der.android.core.p2p.DppFrame
import org.der.android.core.p2p.PeerMesh
import org.der.android.core.p2p.RunAdvancePayload
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Gap #7 -- native receiver for `resource="workflow"` `action="run-advance"`
 * DPP frames. Mirrors the PWA's `WorkflowHandoff.applyIncoming`:
 *
 *  - Case 1: `payload.nextOwner == localDeviceId` -> POST to
 *    `/edge-api/v1/workflows/runs/{runId}/steps/{stepId}/contribute`
 *    with the originating device stamped via [DerApi.contributeStep]'s
 *    deviceId field (server-side maps that to `X-DER-On-Behalf-Of`).
 *  - Case 2 / 3 (not my step): the mesh already handles TTL relay in
 *    [org.der.android.core.p2p.WebRtcPeerMesh.onFrameReceived]; on the
 *    Android CHW client the inbox-queue flow is not operator-facing,
 *    so we log + ignore. An admin-facing device would surface Case 3
 *    through the admin UI instead.
 *
 * Does **not** rebroadcast through [WorkflowRepository.contribute] on
 * the apply path -- that would re-emit a mesh frame and risk a routing
 * loop. Posts directly to [DerApi.contributeStep] instead.
 *
 * Lifecycle: [start] is idempotent; call once at app bootstrap after
 * the mesh has started. [stop] cancels the subscription + releases
 * the coroutine scope.
 */
@Singleton
class WorkflowHandoffReceiver @Inject constructor(
    private val mesh: PeerMesh,
    private val api: DerApi,
    private val identity: DeviceIdentity,
    private val json: Json,
    private val handoverRepository: dagger.Lazy<HandoverRepository>?,
) {
    /** Secondary constructor preserved for pure-JVM unit tests. */
    constructor(
        mesh: PeerMesh,
        api: DerApi,
        identity: DeviceIdentity,
        json: Json,
    ) : this(mesh, api, identity, json, null)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var subscription: Job? = null

    fun start() {
        if (subscription != null) return
        subscription = scope.launch {
            mesh.incoming
                .filter { it.resource == "workflow" && it.action == "run-advance" }
                .collect { frame -> onFrame(frame) }
        }
    }

    fun stop() {
        subscription?.cancel()
        subscription = null
    }

    /** Package-private for the unit test; delegates to the private
     *  apply loop so the test doesn't need to spin up the Flow. */
    internal suspend fun handleFrameForTest(frame: DppFrame) = onFrame(frame)

    private suspend fun onFrame(frame: DppFrame) {
        val element = frame.payload
        if (element == null) {
            Timber.w("run-advance frame %s missing payload; dropping", frame.id)
            return
        }
        val payload = runCatching {
            // Browser peers send payload as a native JSON object;
            // Kotlin peers may send a JSON-string via payloadFromString.
            // Try object-first, then string-fallback so we handle both.
            when (element) {
                is kotlinx.serialization.json.JsonPrimitive ->
                    if (element.isString) {
                        json.decodeFromString(RunAdvancePayload.serializer(), element.content)
                    } else {
                        json.decodeFromJsonElement(RunAdvancePayload.serializer(), element)
                    }
                else -> json.decodeFromJsonElement(RunAdvancePayload.serializer(), element)
            }
        }.getOrElse {
            Timber.w(it, "run-advance payload malformed; dropping frame %s", frame.id)
            return
        }

        val localDevice = identity.deviceId().toString()
        if (payload.nextOwner == null || payload.nextOwner != localDevice) {
            // Not for us. Mesh-level TTL relay already handled by
            // WebRtcPeerMesh.onFrameReceived; admin-facing inbox-queue
            // path is not a CHW client concern.
            Timber.d("run-advance for %s is not for local device %s; skipping apply",
                payload.nextOwner, localDevice)
            return
        }

        // Record into the persistent offline P2P handover vault first so
        // the operator sees the incoming handover on Home / Data Entry /
        // Capture / Handovers even when the DER Edge Server is unreachable.
        runCatching {
            handoverRepository?.get()?.recordIncomingP2pFrame(payload, frame.from)
        }.onFailure { Timber.w(it, "failed to record P2P handover in local vault") }

        // Case 1 -- apply locally when LAN edge is reachable.
        val contribution = payload.contribution ?: ""
        val result = runCatching {
            api.contributeStep(
                runId = payload.runId,
                stepId = payload.completedStep,
                body = ContributeStepRequestDto(payload = contribution, deviceId = localDevice),
            )
        }
        val response = result.getOrNull()
        if (response == null) {
            Timber.w(result.exceptionOrNull(),
                "run-advance apply threw for runId=%s step=%s",
                payload.runId, payload.completedStep)
            return
        }
        if (!response.isSuccessful) {
            Timber.w("run-advance apply rejected for runId=%s step=%s code=%s",
                payload.runId, payload.completedStep, response.code())
            return
        }
        Timber.i("applied peer run-advance runId=%s step=%s from=%s",
            payload.runId, payload.completedStep, frame.from)
    }
}
