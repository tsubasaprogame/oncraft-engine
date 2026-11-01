package org.oncraft.multiplayer.engine

import org.oncraft.multiplayer.model.MultiplayerState
import org.oncraft.multiplayer.model.PlayerRef
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MultiplayerEngineTurnBasedTest {

    @Test
    fun `startTurnBasedTurnOrderSizeIs3`() = runBlocking {
        val players = listOf(
            PlayerRef("p1", "Alice", isHost = true),
            PlayerRef("p2", "Bob"),
            PlayerRef("p3", "Charlie")
        )
        val engine = MultiplayerEngine("p1")
        val result = engine.startTurnBased(players, "p1")

        assertTrue(result is org.oncraft.core.errors.Result.Success)
        val state = (result as org.oncraft.core.errors.Result.Success).value
        assertTrue(state is MultiplayerState.TurnBased)
        assertEquals(3, state.turnOrder.size)
    }

    @Test
    fun `currentTurnPlayerIdIsFirstPlayer`() = runBlocking {
        val players = listOf(
            PlayerRef("p1", "Alice", isHost = true),
            PlayerRef("p2", "Bob"),
            PlayerRef("p3", "Charlie")
        )
        val engine = MultiplayerEngine("p1")
        engine.startTurnBased(players, "p1")

        val result = engine.currentTurnPlayerId()
        assertTrue(result is org.oncraft.core.errors.Result.Success)
        assertEquals("p1", (result as org.oncraft.core.errors.Result.Success).value)
    }

    @Test
    fun `endTurnPassesToNextPlayer`() = runBlocking {
        val players = listOf(
            PlayerRef("p1", "Alice", isHost = true),
            PlayerRef("p2", "Bob"),
            PlayerRef("p3", "Charlie")
        )
        val engine = MultiplayerEngine("p1")
        engine.startTurnBased(players, "p1")

        val result = engine.endTurn()
        assertTrue(result is org.oncraft.core.errors.Result.Success)
        val state = (result as org.oncraft.core.errors.Result.Success).value as MultiplayerState.TurnBased
        assertEquals("p2", state.currentTurnPlayerId)
    }

    @Test
    fun `endTurnWrapsToFirstPlayerIncrementsTurnNumber`() = runBlocking {
        val players = listOf(
            PlayerRef("p1", "Alice", isHost = true),
            PlayerRef("p2", "Bob")
        )
        val engine = MultiplayerEngine("p1")
        engine.startTurnBased(players, "p1")

        engine.endTurn()
        val result = engine.endTurn()
        assertTrue(result is org.oncraft.core.errors.Result.Success)
        val state = (result as org.oncraft.core.errors.Result.Success).value as MultiplayerState.TurnBased
        assertEquals("p1", state.currentTurnPlayerId)
        assertEquals(2, state.turnNumber)
    }

    @Test
    fun `isMyTurnReturnsTrueWhenItIsMyTurn`() = runBlocking {
        val players = listOf(
            PlayerRef("p1", "Alice", isHost = true),
            PlayerRef("p2", "Bob")
        )
        val engine = MultiplayerEngine("p1")
        engine.startTurnBased(players, "p1")

        assertTrue(engine.isMyTurn())
    }

    @Test
    fun `isMyTurnReturnsFalseWhenNotMyTurn`() = runBlocking {
        val players = listOf(
            PlayerRef("p1", "Alice", isHost = true),
            PlayerRef("p2", "Bob")
        )
        val engine = MultiplayerEngine("p1")
        engine.startTurnBased(players, "p1")

        engine.endTurn()
        assertFalse(engine.isMyTurn())
    }
}
