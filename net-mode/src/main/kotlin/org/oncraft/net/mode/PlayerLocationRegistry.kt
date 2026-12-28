package org.oncraft.net.mode

import org.oncraft.core.errors.Result
import org.oncraft.net.NetErrorCode
import org.oncraft.net.NetProtocolException

/** Stable player-to-pocket location used by the authoritative host. */
data class PlayerLocation(
    val playerId: String,
    val pocketId: String,
    val generation: Long,
)

/**
 * Authoritative player -> pocket registry.
 *
 * Default pocket is used when no explicit location exists, preserving the existing
 * single-world behavior. Transitions are owner-side (host) operations.
 */
class PlayerLocationRegistry(
    val defaultPocketId: String = DEFAULT_POCKET_ID,
) {
    private val locations = linkedMapOf<String, PlayerLocation>()
    private var generation: Long = 0L

    fun locationOf(playerId: String): PlayerLocation =
        locations[playerId] ?: PlayerLocation(playerId, defaultPocketId, 0L)

    fun pocketOf(playerId: String): String = locationOf(playerId).pocketId

    /** Assigns default location on admission if absent. */
    fun ensureAssigned(playerId: String): PlayerLocation {
        val existing = locations[playerId]
        if (existing != null) return existing
        val created = PlayerLocation(playerId, defaultPocketId, generation)
        locations[playerId] = created
        return created
    }

    /**
     * Owner-side transition. Rejects blank/unknown player and invalid pocket ids.
     * Same-pocket transition is a no-op and keeps generation stable.
     */
    fun movePlayer(playerId: String, pocketId: String): Result<PlayerLocation> {
        if (playerId.isBlank()) {
            return failure(NetErrorCode.INVALID_FIELD, "playerId must not be blank")
        }
        val normalizedPocket = pocketId.trim()
        if (normalizedPocket.isEmpty()) {
            return failure(NetErrorCode.INVALID_FIELD, "pocketId must not be blank")
        }
        val current = locations[playerId]
            ?: return failure(NetErrorCode.INVALID_FIELD, "Player '$playerId' is not registered")
        if (current.pocketId == normalizedPocket) return Result.Success(current)
        generation += 1
        val next = PlayerLocation(playerId, normalizedPocket, generation)
        locations[playerId] = next
        return Result.Success(next)
    }

    fun remove(playerId: String) {
        locations.remove(playerId)
    }

    fun snapshot(): List<PlayerLocation> = locations.values.toList()

    private fun failure(code: NetErrorCode, message: String): Result.Failure =
        Result.Failure(NetProtocolException(code, message))

    companion object {
        const val DEFAULT_POCKET_ID: String = "default"
    }
}
