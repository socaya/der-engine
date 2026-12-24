package org.der.android.core.p2p

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Parsed ICE server returned by `GET /edge-api/v1/webrtc/ice-servers`.
 * Shape matches what [PeerConnectionFactoryProvider.rtcConfigWith]
 * feeds into `PeerConnection.IceServer.builder`.
 */
data class ResolvedIceServer(
    val urls: List<String>,
    val username: String? = null,
    val credential: String? = null,
)

/**
 * Parses the DER server's `ice-servers` JSON response into
 * [ResolvedIceServer] records. Fetch itself is left to the caller
 * (Retrofit / OkHttp / DerApi client) so we don't drag HTTP wiring
 * into the pure p2p module.
 *
 * Expected shape (matches `IceServerConfigController` on the server):
 *
 * ```
 * { "iceServers": [
 *     { "urls": ["stun:stun.l.google.com:19302"] },
 *     { "urls": ["turn:der.example.org:3478?transport=udp"],
 *       "username": "1734981234:device-abc",
 *       "credential": "aGFzaC1iYXNlNjQ=",
 *       "ttlSeconds": 3600 }
 *   ],
 *   "hasTurn": true,
 *   "turnMode": "rest" }
 * ```
 *
 * Tolerates `urls` being either a single string or an array (WebRTC's
 * own flexibility on this field). Returns `emptyList()` on malformed
 * input so the caller falls back to STUN-only.
 */
object IceServerFetcher {

    private val json = Json { ignoreUnknownKeys = true }

    fun parse(body: String): List<ResolvedIceServer> = try {
        val root = json.parseToJsonElement(body)
        val list = root.jsonObject["iceServers"]?.jsonArray ?: return emptyList()
        list.mapNotNull { server ->
            val obj = server as? JsonObject ?: return@mapNotNull null
            val urls = extractUrls(obj["urls"])
            if (urls.isEmpty()) return@mapNotNull null
            ResolvedIceServer(
                urls = urls,
                username = (obj["username"] as? JsonPrimitive)?.contentOrNull,
                credential = (obj["credential"] as? JsonPrimitive)?.contentOrNull,
            )
        }
    } catch (_: Exception) {
        emptyList()
    }

    private fun extractUrls(el: JsonElement?): List<String> = when (el) {
        null -> emptyList()
        is JsonArray -> el.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        is JsonPrimitive -> listOfNotNull(el.contentOrNull)
        else -> emptyList()
    }
}
