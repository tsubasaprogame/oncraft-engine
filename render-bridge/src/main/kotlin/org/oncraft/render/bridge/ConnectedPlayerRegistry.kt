package org.oncraft.render.bridge

import org.oncraft.core.errors.Result
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.render.api.RenderPlayer

/** Thread-safe connection registry; gameplay mutations still happen on the game thread. */
class ConnectedPlayerRegistry {
    private val lock = Any()
    private val connected = LinkedHashMap<String, PlayerEngine>()

    fun register(player: PlayerEngine) {
        synchronized(lock) { connected[player.playerId] = player }
    }

    fun unregister(playerId: String) {
        synchronized(lock) { connected.remove(playerId) }
    }

    fun find(playerId: String): PlayerEngine? = synchronized(lock) { connected[playerId] }

    suspend fun recipients(exceptPlayerId: String? = null): List<RenderPlayer> {
        val result = mutableListOf<RenderPlayer>()
        for (player in snapshot()) {
            if (player.playerId == exceptPlayerId) continue
            val active = (player.current() as? Result.Success)?.value as? PlayerState.Active ?: continue
            result += RenderPlayer(
                playerId = active.playerId,
                name = active.name,
                reputation = active.reputation,
            )
        }
        return result.sortedBy { it.playerId }
    }

    private fun snapshot(): List<PlayerEngine> = synchronized(lock) { connected.values.toList() }
}
