package org.oncraft.player.model

import org.oncraft.core.errors.Result

interface PlayerSource {
    val id: String
    suspend fun load(): Result<PlayerState>
    suspend fun save(state: PlayerState): Result<Unit>
}
