package org.oncraft.multiplayer.engine

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.multiplayer.model.*

class MultiplayerEngine(
    override val localPlayerId: String,
    initialState: MultiplayerState? = null
) : MultiplayerEngineAPI {

    private var currentState: MultiplayerState? = initialState

    private fun requireState(): MultiplayerState =
        currentState ?: throw OnCraftError.NoActiveMultiplayer("No active multiplayer")

    override suspend fun current(): Result<MultiplayerState> =
        try { Result.Success(requireState()) }
        catch (e: Exception) { Result.Failure(e) }

    override suspend fun mode(): Result<org.oncraft.multiplayer.model.GameMode> =
        try {
            val state = requireState()
            Result.Success(when (state) {
                is MultiplayerState.Single -> org.oncraft.multiplayer.model.GameMode.SINGLE
                is MultiplayerState.TurnBased -> org.oncraft.multiplayer.model.GameMode.TURN_BASED
                is MultiplayerState.Bg3 -> org.oncraft.multiplayer.model.GameMode.BG3
                is MultiplayerState.Async -> org.oncraft.multiplayer.model.GameMode.ASYNC
            })
        } catch (e: Exception) { Result.Failure(e) }

    override suspend fun startSingle(localPlayerName: String): Result<MultiplayerState> =
        try {
            val state = MultiplayerState.Single(
                players = listOf(PlayerRef(localPlayerId, localPlayerName, isHost = true)),
                localPlayerId = localPlayerId
            )
            currentState = state
            Result.Success(state)
        } catch (e: Exception) { Result.Failure(e) }

    override suspend fun startTurnBased(
        players: List<PlayerRef>,
        localPlayerId: String
    ): Result<MultiplayerState> =
        try {
            require(players.isNotEmpty()) { "Players list must not be empty" }
            val state = MultiplayerState.TurnBased(
                players = players,
                localPlayerId = localPlayerId,
                currentTurnPlayerId = players.first().id,
                turnNumber = 1,
                turnOrder = players.map { it.id }
            )
            currentState = state
            Result.Success(state)
        } catch (e: Exception) { Result.Failure(e) }

    override suspend fun endTurn(): Result<MultiplayerState> =
        try {
            val state = requireState()
            if (state !is MultiplayerState.TurnBased) {
                throw OnCraftError.InvalidMode("Not in turn-based mode")
            }
            val tb = state
            val currentIndex = tb.turnOrder.indexOf(tb.currentTurnPlayerId)
            val nextIndex = (currentIndex + 1) % tb.turnOrder.size
            val nextTurnNumber = if (nextIndex == 0) tb.turnNumber + 1 else tb.turnNumber
            val newState = tb.copy(
                currentTurnPlayerId = tb.turnOrder[nextIndex],
                turnNumber = nextTurnNumber
            )
            currentState = newState
            Result.Success(newState)
        } catch (e: Exception) { Result.Failure(e) }

    override suspend fun isMyTurn(): Boolean =
        try {
            val state = requireState()
            if (state is MultiplayerState.TurnBased) {
                state.currentTurnPlayerId == localPlayerId
            } else {
                false
            }
        } catch (e: Exception) { false }

    override suspend fun currentTurnPlayerId(): Result<String> =
        try {
            val state = requireState()
            if (state is MultiplayerState.TurnBased) {
                Result.Success(state.currentTurnPlayerId)
            } else {
                throw OnCraftError.InvalidMode("Not in turn-based mode")
            }
        } catch (e: Exception) { Result.Failure(e) }

    override suspend fun startBg3(
        players: List<PlayerRef>,
        localPlayerId: String,
        random: kotlin.random.Random
    ): Result<MultiplayerState> =
        try {
            val initiative = players
                .map { p -> InitiativeEntry(p.id, random.nextInt(1, 21), 0) }
                .sortedByDescending { it.roll }
                .mapIndexed { idx, e -> e.copy(order = idx) }
            val state = MultiplayerState.Bg3(
                players = players,
                localPlayerId = localPlayerId,
                initiative = initiative,
                currentInitiativeIndex = 0,
                paused = true,
                roundNumber = 1
            )
            currentState = state
            Result.Success(state)
        } catch (e: Exception) { Result.Failure(e) }

    override suspend fun nextInitiative(): Result<MultiplayerState> =
        try {
            val state = requireState()
            if (state !is MultiplayerState.Bg3) {
                throw OnCraftError.InvalidMode("Not in BG3 mode")
            }
            val bg3 = state
            var nextIndex = bg3.currentInitiativeIndex + 1
            var nextRound = bg3.roundNumber
            if (nextIndex >= bg3.initiative.size) {
                nextIndex = 0
                nextRound++
            }
            val newState = bg3.copy(
                currentInitiativeIndex = nextIndex,
                roundNumber = nextRound
            )
            currentState = newState
            Result.Success(newState)
        } catch (e: Exception) { Result.Failure(e) }

    override suspend fun currentInitiativePlayer(): Result<String> =
        try {
            val state = requireState()
            if (state !is MultiplayerState.Bg3) {
                throw OnCraftError.InvalidMode("Not in BG3 mode")
            }
            Result.Success(state.initiative[state.currentInitiativeIndex].playerId)
        } catch (e: Exception) { Result.Failure(e) }

    override suspend fun pause(): Result<MultiplayerState> =
        try {
            val state = requireState()
            if (state !is MultiplayerState.Bg3) {
                throw OnCraftError.InvalidMode("Not in BG3 mode")
            }
            val newState = state.copy(paused = true)
            currentState = newState
            Result.Success(newState)
        } catch (e: Exception) { Result.Failure(e) }

    override suspend fun resume(): Result<MultiplayerState> =
        try {
            val state = requireState()
            if (state !is MultiplayerState.Bg3) {
                throw OnCraftError.InvalidMode("Not in BG3 mode")
            }
            val newState = state.copy(paused = false)
            currentState = newState
            Result.Success(newState)
        } catch (e: Exception) { Result.Failure(e) }

    override suspend fun startAsync(
        players: List<PlayerRef>,
        localPlayerId: String
    ): Result<MultiplayerState> =
        try {
            val waitingFor = players.map { it.id }.filter { it != localPlayerId }
            val state = MultiplayerState.Async(
                players = players,
                localPlayerId = localPlayerId,
                waitingForPlayerIds = waitingFor,
                submittedPlayerIds = emptyList(),
                turnNumber = 1
            )
            currentState = state
            Result.Success(state)
        } catch (e: Exception) { Result.Failure(e) }

    override suspend fun submitAction(playerId: String): Result<MultiplayerState> =
        try {
            val state = requireState()
            if (state !is MultiplayerState.Async) {
                throw OnCraftError.InvalidMode("Not in async mode")
            }
            val async = state
            if (playerId in async.submittedPlayerIds) {
                throw OnCraftError.PlayerNotInGame("Player $playerId already submitted")
            }
            if (playerId !in async.waitingForPlayerIds) {
                throw OnCraftError.PlayerNotInGame("Player $playerId is not waiting for action")
            }
            val newSubmitted = async.submittedPlayerIds + playerId
            val newWaiting = async.waitingForPlayerIds - playerId
            val (newWaitingNext, newTurnNumber) = if (newWaiting.isEmpty()) {
                Pair(async.players.map { it.id }.filter { it != localPlayerId }, async.turnNumber + 1)
            } else {
                Pair(newWaiting, async.turnNumber)
            }
            val newState = async.copy(
                waitingForPlayerIds = newWaitingNext,
                submittedPlayerIds = if (newWaiting.isEmpty()) emptyList() else newSubmitted,
                turnNumber = newTurnNumber
            )
            currentState = newState
            Result.Success(newState)
        } catch (e: Exception) { Result.Failure(e) }

    override suspend fun waitingFor(): Result<List<String>> =
        try {
            val state = requireState()
            if (state !is MultiplayerState.Async) {
                throw OnCraftError.InvalidMode("Not in async mode")
            }
            Result.Success(state.waitingForPlayerIds)
        } catch (e: Exception) { Result.Failure(e) }

    override suspend fun restore(state: MultiplayerState): Result<MultiplayerState> =
        try {
            currentState = state
            Result.Success(state)
        } catch (e: Exception) { Result.Failure(e) }
}
