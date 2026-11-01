package org.oncraft.multiplayer.engine

import org.oncraft.multiplayer.model.MultiplayerState
import org.oncraft.multiplayer.model.PlayerRef
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MultiplayerEngineAsyncTest {

    @Test
    fun `startAsyncWaitingForOtherPlayers`() = runBlocking {
        val players = listOf(
            PlayerRef("p1", "Alice", isHost = true),
            PlayerRef("p2", "Bob"),
            PlayerRef("p3", "Charlie")
        )
        val engine = MultiplayerEngine("p1")
        engine.startAsync(players, "p1")

        val result = engine.waitingFor()
        assertTrue(result is org.oncraft.core.errors.Result.Success)
        assertEquals(listOf("p2", "p3"), (result as org.oncraft.core.errors.Result.Success).value)
    }

    @Test
    fun `submitActionRemovesFromWaiting`() = runBlocking {
        val players = listOf(
            PlayerRef("p1", "Alice", isHost = true),
            PlayerRef("p2", "Bob"),
            PlayerRef("p3", "Charlie")
        )
        val engine = MultiplayerEngine("p1")
        engine.startAsync(players, "p1")

        engine.submitAction("p2")
        val result = engine.waitingFor()
        assertTrue(result is org.oncraft.core.errors.Result.Success)
        assertEquals(listOf("p3"), (result as org.oncraft.core.errors.Result.Success).value)
    }

    @Test
    fun `submitActionLastPlayerStartsNewRound`() = runBlocking {
        val players = listOf(
            PlayerRef("p1", "Alice", isHost = true),
            PlayerRef("p2", "Bob"),
            PlayerRef("p3", "Charlie")
        )
        val engine = MultiplayerEngine("p1")
        engine.startAsync(players, "p1")

        engine.submitAction("p2")
        val result = engine.submitAction("p3")
        assertTrue(result is org.oncraft.core.errors.Result.Success)
        val state = (result as org.oncraft.core.errors.Result.Success).value as MultiplayerState.Async
        assertEquals(listOf("p2", "p3"), state.waitingForPlayerIds)
        assertEquals(2, state.turnNumber)
    }

    @Test
    fun `submitActionWorksAfterRoundReset`() = runBlocking {
        val players = listOf(
            PlayerRef("p1", "Alice", isHost = true),
            PlayerRef("p2", "Bob"),
            PlayerRef("p3", "Charlie")
        )
        val engine = MultiplayerEngine("p1")
        engine.startAsync(players, "p1")

        engine.submitAction("p2")
        engine.submitAction("p3")
        val result = engine.submitAction("p2")
        assertTrue(result is org.oncraft.core.errors.Result.Success)
        val waiting = engine.waitingFor()
        assertTrue(waiting is org.oncraft.core.errors.Result.Success)
        assertEquals(listOf("p3"), (waiting as org.oncraft.core.errors.Result.Success).value)
    }

    @Test
    fun `submitActionUnknownPlayerReturnsFailure`() = runBlocking {
        val players = listOf(
            PlayerRef("p1", "Alice", isHost = true),
            PlayerRef("p2", "Bob")
        )
        val engine = MultiplayerEngine("p1")
        engine.startAsync(players, "p1")

        val result = engine.submitAction("unknown")
        assertTrue(result is org.oncraft.core.errors.Result.Failure)
    }
}
