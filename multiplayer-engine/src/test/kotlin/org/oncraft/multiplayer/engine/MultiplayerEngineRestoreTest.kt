package org.oncraft.multiplayer.engine

import org.oncraft.multiplayer.model.MultiplayerState
import org.oncraft.multiplayer.model.PlayerRef
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MultiplayerEngineRestoreTest {

    @Test
    fun `restoreTurnBasedState`() = runBlocking {
        val players = listOf(
            PlayerRef("p1", "Alice", isHost = true),
            PlayerRef("p2", "Bob")
        )
        val engine = MultiplayerEngine("p1")

        val original = MultiplayerState.TurnBased(
            players = players,
            localPlayerId = "p1",
            currentTurnPlayerId = "p2",
            turnNumber = 5,
            turnOrder = listOf("p1", "p2")
        )

        val result = engine.restore(original)
        assertTrue(result is org.oncraft.core.errors.Result.Success)

        val current = engine.current()
        assertTrue(current is org.oncraft.core.errors.Result.Success)
        val state = (current as org.oncraft.core.errors.Result.Success).value
        assertEquals(original, state)
        assertEquals(5, (state as MultiplayerState.TurnBased).turnNumber)
        assertEquals("p2", state.currentTurnPlayerId)
    }

    @Test
    fun `restoreBg3State`() = runBlocking {
        val players = listOf(
            PlayerRef("p1", "Alice", isHost = true),
            PlayerRef("p2", "Bob")
        )
        val engine = MultiplayerEngine("p1")

        val original = MultiplayerState.Bg3(
            players = players,
            localPlayerId = "p1",
            initiative = listOf(
                org.oncraft.multiplayer.model.InitiativeEntry("p1", 18, 0),
                org.oncraft.multiplayer.model.InitiativeEntry("p2", 14, 1)
            ),
            currentInitiativeIndex = 1,
            paused = false,
            roundNumber = 3
        )

        engine.restore(original)
        val current = engine.current()
        assertTrue(current is org.oncraft.core.errors.Result.Success)
        val state = (current as org.oncraft.core.errors.Result.Success).value as MultiplayerState.Bg3
        assertEquals(3, state.roundNumber)
        assertEquals(false, state.paused)
        assertEquals(1, state.currentInitiativeIndex)
    }
}
