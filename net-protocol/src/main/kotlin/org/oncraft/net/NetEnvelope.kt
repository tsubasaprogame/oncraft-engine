package org.oncraft.net

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonPropertyOrder
import java.security.MessageDigest

/**
 * Versioned protocol envelope.
 *
 * JSON field order is fixed by [JsonPropertyOrder] and by [NetJson], which builds the object
 * explicitly. `sequence` and `tick` are non-negative signed 64-bit counters.
 *
 * `sessionId` is empty only for [ClientHello]; every other message carries the id assigned by
 * [ServerWelcome]. `playerId` is the sender's stable identity.
 */
@JsonPropertyOrder("schemaVersion", "type", "sessionId", "playerId", "sequence", "tick", "payload")
data class NetEnvelope @JsonCreator constructor(
    @JsonProperty("schemaVersion") val schemaVersion: Int = NetProtocol.CURRENT_VERSION,
    @JsonProperty("type") val type: NetPayloadType,
    @JsonProperty("sessionId") val sessionId: String,
    @JsonProperty("playerId") val playerId: String,
    @JsonProperty("sequence") val sequence: Long,
    @JsonProperty("tick") val tick: Long,
    @JsonProperty("payload") val payload: NetPayload,
)

/**
 * Deterministic checksum used by [Snapshot].
 *
 * SHA-256 over the UTF-8 bytes of the state string (`null` hashes as an empty string), rendered
 * as lowercase hexadecimal. No platform line separators, wall clock or RNG participate.
 */
object NetChecksum {
    fun of(state: String?): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest((state ?: "").toByteArray(Charsets.UTF_8))
        return buildString(digest.size * 2) {
            for (byte in digest) {
                val value = byte.toInt() and 0xFF
                append(HEX[value ushr 4])
                append(HEX[value and 0x0F])
            }
        }
    }

    private const val HEX = "0123456789abcdef"
}
