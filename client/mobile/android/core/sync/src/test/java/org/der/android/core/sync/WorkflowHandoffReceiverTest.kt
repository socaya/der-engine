package org.der.android.core.sync

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.der.android.core.data.device.DeviceIdentity
import org.der.android.core.data.network.ContributeStepRequestDto
import org.der.android.core.data.network.ContributeStepResponseDto
import org.der.android.core.data.network.DerApi
import org.der.android.core.p2p.DppFrame
import org.der.android.core.p2p.DppFrameType
import org.der.android.core.p2p.PeerMesh
import org.der.android.core.p2p.RunAdvancePayload
import org.junit.Assert.assertEquals
import org.junit.Test
import okhttp3.ResponseBody.Companion.toResponseBody
import retrofit2.Response
import java.util.UUID

/**
 * Gap #7 -- verifies the Android receiver's apply path for
 * `workflow.run-advance` DPP frames. Pure-JVM; no Android SDK.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WorkflowHandoffReceiverTest {

    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    private fun receiver(
        localDeviceId: UUID = UUID.fromString("00000000-0000-0000-0000-00000000aaaa"),
        api: DerApi = mockk(relaxed = true),
    ): Pair<WorkflowHandoffReceiver, DerApi> {
        val mesh: PeerMesh = mockk(relaxed = true)
        every { mesh.incoming } returns MutableSharedFlow()
        val identity: DeviceIdentity = mockk()
        coEvery { identity.deviceId() } returns localDeviceId
        return WorkflowHandoffReceiver(mesh, api, identity, json) to api
    }

    private fun frame(payload: RunAdvancePayload): DppFrame =
        DppFrame(
            type = DppFrameType.DATA,
            resource = "workflow",
            action = "run-advance",
            id = "op-${payload.runId}",
            from = "device-sender",
            to = payload.nextOwner,
            payload = json.encodeToJsonElement(RunAdvancePayload.serializer(), payload),
        )

    @Test fun appliesViaDerApiWhenNextOwnerIsLocal() = runTest {
        val local = UUID.fromString("00000000-0000-0000-0000-00000000aaaa")
        val api: DerApi = mockk(relaxed = true)
        coEvery { api.contributeStep(any(), any(), any()) } returns Response.success(
            ContributeStepResponseDto(completed = true))
        val (rx, _) = receiver(localDeviceId = local, api = api)

        rx.handleFrameForTest(frame(RunAdvancePayload(
            runId = "r1", workflowId = "wf1",
            completedStep = "s1", nextStep = "s2",
            nextOwner = local.toString(),
            contribution = "{\"bp\":\"120/80\"}",
            businessKey = "p-42",
        )))

        coVerify(exactly = 1) {
            api.contributeStep(
                runId = "r1", stepId = "s1",
                body = ContributeStepRequestDto(
                    payload = "{\"bp\":\"120/80\"}",
                    deviceId = local.toString()))
        }
    }

    @Test fun skipsApplyWhenNextOwnerIsRemote() = runTest {
        val local = UUID.fromString("00000000-0000-0000-0000-00000000aaaa")
        val api: DerApi = mockk(relaxed = true)
        val (rx, _) = receiver(localDeviceId = local, api = api)

        rx.handleFrameForTest(frame(RunAdvancePayload(
            runId = "r1", workflowId = "wf1",
            completedStep = "s1", nextStep = "s2",
            nextOwner = "00000000-0000-0000-0000-00000000bbbb", // not us
            contribution = "{}",
            businessKey = "p-42",
        )))

        coVerify(exactly = 0) { api.contributeStep(any(), any(), any()) }
    }

    @Test fun skipsApplyWhenNextOwnerIsNull() = runTest {
        val api: DerApi = mockk(relaxed = true)
        val (rx, _) = receiver(api = api)

        rx.handleFrameForTest(frame(RunAdvancePayload(
            runId = "r1", workflowId = "wf1",
            completedStep = "s1", nextStep = null,
            nextOwner = null,
            contribution = "{}",
            businessKey = "p-42",
        )))

        coVerify(exactly = 0) { api.contributeStep(any(), any(), any()) }
    }

    @Test fun malformedPayloadIsDroppedQuietly() = runTest {
        val api: DerApi = mockk(relaxed = true)
        val (rx, _) = receiver(api = api)

        rx.handleFrameForTest(DppFrame(
            type = DppFrameType.DATA,
            resource = "workflow",
            action = "run-advance",
            id = "op-bad",
            from = "device-sender",
            to = "00000000-0000-0000-0000-00000000aaaa",
            // A JSON string whose content isn't a valid payload
            // object -- forces the receiver's parse to fail.
            payload = kotlinx.serialization.json.JsonPrimitive("{not valid json"),
        ))

        coVerify(exactly = 0) { api.contributeStep(any(), any(), any()) }
    }

    @Test fun missingPayloadIsDroppedQuietly() = runTest {
        val api: DerApi = mockk(relaxed = true)
        val (rx, _) = receiver(api = api)

        rx.handleFrameForTest(DppFrame(
            type = DppFrameType.DATA,
            resource = "workflow",
            action = "run-advance",
            id = "op-nopayload",
            from = "device-sender",
            to = "00000000-0000-0000-0000-00000000aaaa",
            payload = null,
        ))

        coVerify(exactly = 0) { api.contributeStep(any(), any(), any()) }
    }

    @Test fun nonSuccessfulResponseLogsButDoesNotThrow() = runTest {
        val local = UUID.fromString("00000000-0000-0000-0000-00000000aaaa")
        val api: DerApi = mockk(relaxed = true)
        coEvery { api.contributeStep(any(), any(), any()) } returns Response.error(
            500, "".toResponseBody(null))
        val (rx, _) = receiver(localDeviceId = local, api = api)

        // Must not throw; log-and-move-on.
        rx.handleFrameForTest(frame(RunAdvancePayload(
            runId = "r1", workflowId = "wf1",
            completedStep = "s1", nextStep = null,
            nextOwner = local.toString(),
            contribution = "{}",
            businessKey = "p-42",
        )))

        coVerify(exactly = 1) { api.contributeStep(any(), any(), any()) }
    }

    @Test fun payloadParserDecodesMergeHint() {
        val raw = """
            {
              "runId":"r1","workflowId":"wf1","completedStep":"s1","nextStep":"s2",
              "nextOwner":"dev-A","contribution":"{}","businessKey":"p-1",
              "mergeHint":{"logicalKey":"EVENT:event-1","clientTimestamp":"2026-12-25T10:00:00Z","numericValue":14.0}
            }
        """.trimIndent()
        val parsed = json.decodeFromString(RunAdvancePayload.serializer(), raw)
        assertEquals("EVENT:event-1", parsed.mergeHint?.logicalKey)
        assertEquals(14.0, parsed.mergeHint?.numericValue!!, 0.0001)
    }
}
