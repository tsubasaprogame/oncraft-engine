package org.oncraft.multiplayer.model

import org.oncraft.core.errors.Result

interface MultiplayerSource {
    val id: String
    suspend fun load(): Result<MultiplayerState>
    suspend fun save(state: MultiplayerState): Result<Unit>
}
