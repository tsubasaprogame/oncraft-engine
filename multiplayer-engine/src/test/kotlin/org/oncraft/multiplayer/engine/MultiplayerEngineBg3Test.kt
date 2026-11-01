package org.oncraft.multiplayer.engine

import org.oncraft.multiplayer.model.InitiativeEntry
import org.oncraft.multiplayer.model.MultiplayerState
import org.oncraft.multiplayer.model.PlayerRef
import kotlinx.coroutines.runBlocking
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MultiplayerEngineBg3Test {

    @Test
    fun `startBg3InitiativeSizeIs3`() = runBlocking {
        val players = listOf(
            PlayerRef("p1", "Alice", isHost = true),
            PlayerRef("p2", "Bob"),
            PlayerRef("p3", "Charlie")
        )
        val engine = MultiplayerEngine("p2")
        val result = engine.startBg3(players, "p2", Random(42))

        assertTrue(result is org.oncraft.core.errors.Result.Success)
        val state = (result as org.oncraft.core.errors.Result.Success).value
        assertTrue(state is MultiplayerState.Bg3)
        assertEquals(3, state.initiative.size)
    }

    @Test
    fun `initiativeSortedByRollDesc`() = runBlocking {
        val players = listOf(
            PlayerRef("p1", "Alice", isHost = true),
            PlayerRef("p2", "Bob"),
            PlayerRef("p3", "Charlie")
        )
        val engine = MultiplayerEngine("p2")
        val result = engine.startBg3(players, "p2", Random(42))

        val state = (result as org.oncraft.core.errors.Result.Success).value as MultiplayerState.Bg3
        for (i in 1 until state.initiative.size) {
            assertTrue(state.initiative[i - 1].roll >= state.initiative[i].roll)
        }
    }

    @Test
    fun `initiativeOrdersAre012`() = runBlocking {
        val players = listOf(
            PlayerRef("p1", "Alice", isHost = true),
            PlayerRef("p2", "Bob"),
            PlayerRef("p3", "Charlie")
        )
        val engine = MultiplayerEngine("p2")
        val result = engine.startBg3(players, "p2", Random(42))

        val state = (result as org.oncraft.core.errors.Result.Success).value as MultiplayerState.Bg3
        assertEquals(listOf(0, 1, 2), state.initiative.map { it.order })
    }

    @Test
    fun `nextInitiativeIncrementsIndex`() = runBlocking {
        val players = listOf(
            PlayerRef("p1", "Alice", isHost = true),
            PlayerRef("p2", "Bob"),
            PlayerRef("p3", "Charlie")
        )
        val engine = MultiplayerEngine("p2")
        engine.startBg3(players, "p2", Random(42))

        val result = engine.nextInitiative()
        assertTrue(result is org.oncraft.core.errors.Result.Success)
        val state = (result as org.oncraft.core.errors.Result.Success).value as MultiplayerState.Bg3
        assertEquals(1, state.currentInitiativeIndex)
    }

    @Test
    fun `nextInitiativeWrapsIncrementsRound`() = runBlocking {
        val players = listOf(
            PlayerRef("p1", "Alice", isHost = true),
            PlayerRef("p2", "Bob"),
            PlayerRef("p3", "Charlie")
        )
        val engine = MultiplayerEngine("p2")
        engine.startBg3(players, "p2", Random(42))

        engine.nextInitiative()
        engine.nextInitiative()
        val result = engine.nextInitiative()

        val state = (result as org.oncraft.core.errors.Result.Success).value as MultiplayerState.Bg3
        assertEquals(0, state.currentInitiativeIndex)
        assertEquals(2, state.roundNumber)
    }

    @Test
    fun `pauseAndResumeTogglePaused`() = runBlocking {
        val players = listOf(
            PlayerRef("p1", "Alice", isHost = true),
            PlayerRef("p2", "Bob")
        )
        val engine = MultiplayerEngine("p2")
        engine.startBg3(players, "p2", Random(42))

        val paused = engine.pause()
        assertTrue(paused is org.oncraft.core.errors.Result.Success)
        val state1 = (paused as org.oncraft.core.errors.Result.Success).value as MultiplayerState.Bg3
        assertTrue(state1.paused)

        val resumed = engine.resume()
        assertTrue(resumed is org.oncraft.core.errors.Result.Success)
        val state2 = (resumed as org.oncraft.core.errors.Result.Success).value as MultiplayerState.Bg3
        assertFalse(state2.paused)
    }

    @Test
    fun `currentInitiativePlayerReturnsCorrectPlayerId`() = runBlocking {
        val players = listOf(
            PlayerRef("p1", "Alice", isHost = true),
            PlayerRef("p2", "Bob")
        )
        val engine = MultiplayerEngine("p2")
        engine.startBg3(players, "p2", Random(42))

        val result = engine.currentInitiativePlayer()
        assertTrue(result is org.oncraft.core.errors.Result.Success)
        val state = engine.current() as org.oncraft.core.errors.Result.Success
        val bg3State = state.value as MultiplayerState.Bg3
        assertEquals(bg3State.initiative[0].playerId, (result as org.oncraft.core.errors.Result.Success).value)
    }
}
