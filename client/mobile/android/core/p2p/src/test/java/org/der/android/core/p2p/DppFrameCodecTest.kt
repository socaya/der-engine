package org.der.android.core.p2p

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DPP/1 wire codec invariants. Both sides -- the Kotlin native
 * client and the TypeScript PWA -- have to encode + decode to the
 * same shape, otherwise a peer handshake between a tablet and a
 * laptop in the same clinic breaks.
 *
 * Breaking this test breaks mesh interop.
 */
class DppFrameCodecTest {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    @Test fun roundTrip() {
        val original = DppFrame(
            type = DppFrameType.DATA,
            seq = 7,
            resource = "workflow",
            action = "run-advance",
            id = "f-1",
            from = "device-A",
            to = "device-B",
            ttl = 2,
            payload = DppFrame.payloadFromString("""{"stepId":7}""", json),
        )
        val wire = json.encodeToString(DppFrame.serializer(), original)
        val decoded = json.decodeFromString(DppFrame.serializer(), wire)
        assertEquals(original, decoded)
    }

    @Test fun defaultsOmittedOnWireButRestoredOnDecode() {
        val f = DppFrame(
            type = DppFrameType.HELLO,
            seq = 1,
            resource = "control",
            action = "hello",
            id = "h-1",
            from = "device-A",
        )
        val wire = json.encodeToString(DppFrame.serializer(), f)
        val decoded = json.decodeFromString(DppFrame.serializer(), wire)
        assertEquals(DPP_VERSION, decoded.dpp)
        assertEquals(RELAY_DEFAULT_TTL, decoded.ttl)
    }

    @Test fun unknownFieldsAccepted() {
        val raw = """
            {"dpp":1,"type":"DATA","seq":2,"resource":"workflow","action":"run-advance",
             "id":"f-2","from":"A","to":"B","ttl":1,"payload":null,
             "futureField":"should not break"}
        """.trimIndent()
        val decoded = json.decodeFromString(DppFrame.serializer(), raw)
        assertEquals("f-2", decoded.id)
    }

    /**
     * Accept a frame that was encoded by the TypeScript PWA
     * (client/runtime/src/p2p/derPeerProtocol.ts) -- no `id/from/to`
     * extensions, payload as native JSON object, type=DATA, seq
     * present.
     */
    @Test fun decodesPwaWireFormat() {
        val raw = """
            {"dpp":1,"type":"DATA","seq":42,
             "resource":"workflow","action":"run-advance",
             "payload":{"runId":"r1","completedStep":"s1"},
             "ttl":3}
        """.trimIndent()
        val decoded = json.decodeFromString(DppFrame.serializer(), raw)
        assertEquals(DppFrameType.DATA, decoded.type)
        assertEquals(42, decoded.seq)
        assertEquals("workflow", decoded.resource)
        assertEquals("run-advance", decoded.action)
        assertNull(decoded.id)
        assertNull(decoded.from)
        val obj = decoded.payload as JsonObject
        assertEquals("r1", obj["runId"]?.jsonPrimitive?.content)
        assertEquals("s1", obj["completedStep"]?.jsonPrimitive?.content)
    }

    /**
     * Encode a Kotlin-authored frame and verify the wire text uses
     * the PWA field names (`dpp`, `type: DATA`, `seq`) rather than
     * the pre-alignment Kotlin names (`v`, `type: FRAME`). Guards
     * against regressions that would silently break browser peers.
     */
    @Test fun encodesPwaCompatibleWireFormat() {
        val f = DppFrame(
            type = DppFrameType.DATA,
            seq = 5,
            resource = "workflow",
            action = "run-advance",
            payload = DppFrame.payloadFromString("""{"ok":true}""", json),
        )
        val wire = json.encodeToString(DppFrame.serializer(), f)
        assertTrue("wire must carry PWA version field `dpp`", wire.contains(""""dpp":1"""))
        assertTrue("wire must carry PWA type name `DATA`", wire.contains(""""type":"DATA""""))
        assertTrue("wire must carry PWA sequence field `seq`", wire.contains(""""seq":5"""))
        assertTrue("payload must be native JSON (not string-escaped)",
            wire.contains(""""payload":{"ok":true}"""))
    }

    @Test fun payloadStringRoundTripAcrossWireFormats() {
        val f = DppFrame(
            type = DppFrameType.DATA,
            seq = 1,
            resource = "workflow",
            action = "run-advance",
            payload = DppFrame.payloadFromString("""{"a":1}""", json),
        )
        // payloadAsString() is how DER callers extract the original
        // JSON they built. Must survive a wire round-trip.
        val wire = json.encodeToString(DppFrame.serializer(), f)
        val decoded = json.decodeFromString(DppFrame.serializer(), wire)
        assertEquals("""{"a":1}""", decoded.payloadAsString())
    }

    @Test fun errorFrameShape() {
        val f = DppFrame(
            type = DppFrameType.NACK,
            seq = 10,
            ackSeq = 7,
            error = DppErrorFrame(code = "HANDLER_NOT_REGISTERED",
                                   message = "no handler for workflow.run-advance"),
        )
        val wire = json.encodeToString(DppFrame.serializer(), f)
        val decoded = json.decodeFromString(DppFrame.serializer(), wire)
        assertEquals(DppFrameType.NACK, decoded.type)
        assertEquals(7, decoded.ackSeq)
        assertNotNull(decoded.error)
        assertEquals("HANDLER_NOT_REGISTERED", decoded.error?.code)
    }
}
