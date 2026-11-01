package org.oncraft.app.save.sections

import kotlinx.coroutines.runBlocking
import org.oncraft.core.errors.Result
import org.oncraft.multiplayer.engine.MultiplayerEngineAPI
import org.oncraft.multiplayer.model.MultiplayerState
import org.oncraft.save.model.SaveSection
import org.oncraft.save.model.stubs.InitiativeSnapshot
import org.oncraft.save.model.stubs.MultiplayerSnapshot
import org.oncraft.save.model.stubs.PlayerSnapshot

class MultiplayerSaveSection(
    private val engine: MultiplayerEngineAPI
) : SaveSection {

    override val sectionId: String = "multiplayer"
    override val sectionVersion: Int = 1

    override fun serialize(): Any {
        val state = (runBlocking { engine.current() } as? Result.Success)?.value
            ?: return MultiplayerSnapshot()

        val players = state.players.map {
            PlayerSnapshot(it.id, it.name, it.isHost, it.isMaster)
        }

        return when (state) {
            is MultiplayerState.Single -> MultiplayerSnapshot(
                mode = "SINGLE",
                players = players,
                localPlayerId = state.localPlayerId
            )
            is MultiplayerState.TurnBased -> MultiplayerSnapshot(
                mode = "TURN_BASED",
                players = players,
                localPlayerId = state.localPlayerId,
                currentTurnPlayerId = state.currentTurnPlayerId,
                turnNumber = state.turnNumber
            )
            is MultiplayerState.Bg3 -> MultiplayerSnapshot(
                mode = "BG3",
                players = players,
                localPlayerId = state.localPlayerId,
                initiative = state.initiative.map {
                    InitiativeSnapshot(it.playerId, it.roll, it.order)
                },
                currentInitiativeIndex = state.currentInitiativeIndex,
                paused = state.paused,
                roundNumber = state.roundNumber
            )
            is MultiplayerState.Async -> MultiplayerSnapshot(
                mode = "ASYNC",
                players = players,
                localPlayerId = state.localPlayerId,
                waitingForPlayerIds = state.waitingForPlayerIds,
                submittedPlayerIds = state.submittedPlayerIds,
                turnNumber = state.turnNumber
            )
        }
    }
}
