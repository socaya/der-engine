package org.der.android.core.p2p

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

/**
 * DER Peer Protocol v1 frame. Kotlin twin of
 * [client/runtime/src/p2p/derPeerProtocol.ts] -- same wire format on
 * both sides so a native Android peer and a browser PWA peer can
 * exchange frames over the same WebRTC data channel.
 *
 * ## Wire-level fields (match PWA verbatim)
 *   - `dpp`     protocol version (1).
 *   - `type`    `HELLO | WELCOME | DATA | ACK | NACK | RELAY | BYE`.
 *   - `seq`     sender-local monotonically-increasing sequence
 *               number, correlates ACK/NACK back to the originating
 *               send().
 *   - `ackSeq`  present on ACK/NACK/WELCOME; echoes the sender's
 *               `seq` so they can resolve the inflight promise.
 *   - `resource`,`action`  routes the frame to a registered handler.
 *   - `ttl`     relay hop budget (default 3, decremented each relay).
 *   - `route`   target device id for RELAY frames.
 *   - `payload` opaque JSON. Native `JsonElement` keeps interop
 *               with the PWA (which treats payload as `unknown`)
 *               without forcing String-escape games.
 *   - `error`   present on NACK; carries structured failure context.
 *
 * ## DER-only extension fields
 *   - `id`      correlates `runId:stepId` for workflow-advance
 *               frames. The PWA ignores it (unknown keys) and the
 *               Kotlin side uses it for dedup + WorkflowRepository
 *               routing.
 *   - `from`    sender device id. PWA tracks this at the session
 *               layer instead, but stamping it on the frame keeps
 *               the Kotlin receivers simpler.
 *   - `to`      target device for broadcast-vs-point-to-point
 *               addressing. Semantically overlaps with `route`;
 *               the mesh treats either as "next-hop device id".
 *
 * Phase B+ may collapse `id/from/to` into PWA's session+seq+route
 * model once the WebRtcPeerMesh refactor lands.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class DppFrame(
    // @EncodeDefault forces the kotlinx serializer to emit these
    // fields on the wire even when they match the default. Without
    // it, `encodeDefaults = false` (the Hilt-provided default) would
    // omit `dpp` / `ttl`, and the PWA receiver -- which rejects any
    // frame missing `dpp` -- would drop every Kotlin-encoded frame.
    @EncodeDefault val dpp: Int = DPP_VERSION,
    val type: DppFrameType,
    @EncodeDefault val seq: Int = 0,
    val ackSeq: Int? = null,
    val resource: String? = null,
    val action: String? = null,
    @EncodeDefault val ttl: Int = RELAY_DEFAULT_TTL,
    val route: String? = null,
    val payload: JsonElement? = null,
    val error: DppErrorFrame? = null,
    val id: String? = null,
    val from: String? = null,
    val to: String? = null,
) {
    /** Return the payload as a raw JSON string, or `null` when
     *  absent. Convenience for callers that pre-serialized their
     *  payload (e.g. `WorkflowRepository.broadcastAdvance`). */
    fun payloadAsString(): String? = when (val p = payload) {
        null -> null
        is JsonPrimitive -> if (p.isString) p.content else p.toString()
        else -> p.toString()
    }

    companion object {
        /** Wrap a pre-serialized JSON string into a JsonElement so
         *  the resulting frame produces native JSON on the wire
         *  (what the PWA expects) rather than an escaped string.
         *  Falls back to a JsonPrimitive if the input isn't valid
         *  JSON -- same behaviour as the PWA's permissive `unknown`. */
        fun payloadFromString(raw: String?, json: Json = Json): JsonElement? {
            if (raw == null) return null
            return runCatching { json.parseToJsonElement(raw) }
                .getOrElse { JsonPrimitive(raw) }
        }
    }
}

@Serializable
enum class DppFrameType { HELLO, WELCOME, DATA, ACK, NACK, RELAY, BYE }

@Serializable
data class DppErrorFrame(val code: String, val message: String)

const val DPP_VERSION = 1
const val RELAY_DEFAULT_TTL = 3
