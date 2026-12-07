package org.oncraft.multiplayer.engine

import org.oncraft.core.errors.Result
import org.oncraft.multiplayer.model.GameMode
import org.oncraft.multiplayer.model.MultiplayerState
import org.oncraft.multiplayer.model.PlayerRef

interface MultiplayerEngineAPI {
    val localPlayerId: String

    suspend fun current(): Result<MultiplayerState>
    suspend fun mode(): Result<GameMode>

    // SINGLE
    suspend fun startSingle(localPlayerName: String): Result<MultiplayerState>

    // TURN_BASED
    suspend fun startTurnBased(
        players: List<PlayerRef>,
        localPlayerId: String
    ): Result<MultiplayerState>

    suspend fun endTurn(): Result<MultiplayerState>
    suspend fun isMyTurn(): Boolean
    suspend fun currentTurnPlayerId(): Result<String>

    // BG3
    suspend fun startBg3(
        players: List<PlayerRef>,
        localPlayerId: String,
        random: kotlin.random.Random = kotlin.random.Random.Default
    ): Result<MultiplayerState>

    suspend fun nextInitiative(): Result<MultiplayerState>
    suspend fun currentInitiativePlayer(): Result<String>
    suspend fun pause(): Result<MultiplayerState>
    suspend fun resume(): Result<MultiplayerState>

    // ASYNC
    suspend fun startAsync(
        players: List<PlayerRef>,
        localPlayerId: String
    ): Result<MultiplayerState>

    suspend fun submitAction(playerId: String): Result<MultiplayerState>
    suspend fun waitingFor(): Result<List<String>>

    // Restore
    suspend fun restore(state: MultiplayerState): Result<MultiplayerState>
}
