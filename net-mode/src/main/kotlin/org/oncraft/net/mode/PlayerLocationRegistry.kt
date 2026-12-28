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
 * single-world behavior. Known pocket IDs are explicit: the default pocket is registered
 * on creation, and other pockets must be registered before players can move into them.
 * Transitions are owner-side (host) operations.
 */
class PlayerLocationRegistry(
    val defaultPocketId: String = DEFAULT_POCKET_ID,
) {
    private val knownPockets = linkedSetOf<String>()
    private val locations = linkedMapOf<String, PlayerLocation>()
    private var generation: Long = 0L

    init {
        require(defaultPocketId.isNotBlank()) { "defaultPocketId must not be blank" }
        knownPockets += defaultPocketId
    }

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

    /** Registers a known pocket ID. Fails when blank or already registered. */
    fun registerPocket(pocketId: String): Result<String> {
        val normalized = normalizePocketId(pocketId)
            ?: return failure(NetErrorCode.INVALID_FIELD, "pocketId must not be blank")
        if (!knownPockets.add(normalized)) {
            return failure(NetErrorCode.INVALID_FIELD, "Pocket '$normalized' is already registered")
        }
        return Result.Success(normalized)
    }

    /**
     * Unregisters a known pocket ID. Fails when unknown, default, or occupied by any player.
     */
    fun unregisterPocket(pocketId: String): Result<String> {
        val normalized = normalizePocketId(pocketId)
            ?: return failure(NetErrorCode.INVALID_FIELD, "pocketId must not be blank")
        if (normalized == defaultPocketId) {
            return failure(NetErrorCode.INVALID_FIELD, "Default pocket '$normalized' cannot be unregistered")
        }
        if (normalized !in knownPockets) {
            return failure(NetErrorCode.INVALID_FIELD, "Pocket '$normalized' is not registered")
        }
        val occupant = locations.values.firstOrNull { it.pocketId == normalized }
        if (occupant != null) {
            return failure(
                NetErrorCode.INVALID_FIELD,
                "Pocket '$normalized' is occupied by '${occupant.playerId}'",
            )
        }
        knownPockets.remove(normalized)
        return Result.Success(normalized)
    }

    fun isKnownPocket(pocketId: String): Boolean {
        val normalized = normalizePocketId(pocketId) ?: return false
        return normalized in knownPockets
    }

    fun knownPocketIds(): List<String> = knownPockets.toList()

    /**
     * Owner-side transition. Rejects blank/unknown player, invalid/unknown pocket ids.
     * Same-pocket transition is a no-op and keeps generation stable.
     */
    fun movePlayer(playerId: String, pocketId: String): Result<PlayerLocation> {
        if (playerId.isBlank()) {
            return failure(NetErrorCode.INVALID_FIELD, "playerId must not be blank")
        }
        val normalizedPocket = normalizePocketId(pocketId)
            ?: return failure(NetErrorCode.INVALID_FIELD, "pocketId must not be blank")
        if (normalizedPocket !in knownPockets) {
            return failure(NetErrorCode.INVALID_FIELD, "Pocket '$normalizedPocket' is not registered")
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

    private fun normalizePocketId(pocketId: String): String? {
        val normalized = pocketId.trim()
        return normalized.ifEmpty { null }
    }

    private fun failure(code: NetErrorCode, message: String): Result.Failure =
        Result.Failure(NetProtocolException(code, message))

    companion object {
        const val DEFAULT_POCKET_ID: String = "default"
    }
}
