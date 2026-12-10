package org.oncraft.net.discovery

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper

/**
 * One LAN room announcement.
 *
 * Discovery is deliberately unauthenticated: it only advertises where to dial and never carries
 * the shared secret, certificates or world state. A client must still pass the normal TLS and
 * `clientHello` authentication when it connects to [gamePort].
 */
data class RoomAdvertisement(
    val name: String,
    val gamePort: Int,
    val players: Int = 0,
    val maxPlayers: Int = DEFAULT_MAX_PLAYERS,
    val tls: Boolean = false,
    val authRequired: Boolean = false,
) {
    init {
        require(name.isNotBlank() && name.length <= MAX_NAME_LENGTH) {
            "name must be 1..$MAX_NAME_LENGTH characters"
        }
        require(name.none { it.isISOControl() }) { "name must not contain control characters" }
        require(gamePort in 1..65_535) { "gamePort must be in 1..65535, got $gamePort" }
        require(maxPlayers in 1..MAX_PLAYERS) { "maxPlayers must be in 1..$MAX_PLAYERS" }
        require(players in 0..maxPlayers) { "players must be in 0..$maxPlayers" }
    }

    companion object {
        const val MAX_NAME_LENGTH: Int = 64
        const val MAX_PLAYERS: Int = 64
        const val DEFAULT_MAX_PLAYERS: Int = 8
    }
}

/** A room heard on the local network, paired with the datagram source address. */
data class DiscoveredRoom(
    val name: String,
    val host: String,
    val gamePort: Int,
    val players: Int,
    val maxPlayers: Int,
    val tls: Boolean,
    val authRequired: Boolean,
)

/**
 * Canonical, versioned JSON for one UDP datagram.
 *
 * Unknown fields are ignored so newer hosts can add metadata without breaking older clients.
 * Anything with a different magic, schema version or type is ignored rather than reported: the
 * listener must be safe against unrelated UDP traffic on the same port.
 */
internal object DiscoveryCodec {
    const val MAGIC: String = "oncraft-lan"
    const val SCHEMA_VERSION: Int = 1
    const val TYPE_ROOM: String = "room"

    private val mapper = jacksonObjectMapper()

    fun encode(room: RoomAdvertisement): ByteArray {
        val payload = linkedMapOf<String, Any>(
            "magic" to MAGIC,
            "schemaVersion" to SCHEMA_VERSION,
            "type" to TYPE_ROOM,
            "name" to room.name,
            "gamePort" to room.gamePort,
            "players" to room.players,
            "maxPlayers" to room.maxPlayers,
            "tls" to room.tls,
            "authRequired" to room.authRequired,
        )
        return mapper.writeValueAsBytes(payload)
    }

    fun decode(bytes: ByteArray): RoomAdvertisement? {
        val node = runCatching { mapper.readTree(bytes) }.getOrNull() ?: return null
        if (!node.isObject) return null
        if (node.path("magic").asText() != MAGIC) return null
        if (!node.path("schemaVersion").isIntegralNumber) return null
        if (node.path("schemaVersion").asInt() != SCHEMA_VERSION) return null
        if (node.path("type").asText() != TYPE_ROOM) return null
        if (!node.has("name") || !node.has("gamePort")) return null
        if (!node.path("name").isTextual || !node.path("gamePort").isIntegralNumber) return null
        if (!node.path("players").isIntegralNumber || !node.path("maxPlayers").isIntegralNumber) {
            return null
        }
        if (!node.path("tls").isBoolean || !node.path("authRequired").isBoolean) return null
        return runCatching {
            RoomAdvertisement(
                name = node.path("name").asText(),
                gamePort = node.path("gamePort").asInt(),
                players = node.path("players").asInt(),
                maxPlayers = node.path("maxPlayers").asInt(),
                tls = node.path("tls").asBoolean(),
                authRequired = node.path("authRequired").asBoolean(),
            )
        }.getOrNull()
    }
}
