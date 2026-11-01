package org.oncraft.multiplayer.engine

import org.oncraft.multiplayer.model.MultiplayerState
import org.oncraft.multiplayer.model.PlayerRef
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MultiplayerEngineSingleTest {

    @Test
    fun `startSingleModeIsSingle`() = runBlocking {
        val engine = MultiplayerEngine("p1")
        engine.startSingle("Alice")

        val mode = engine.mode()
        assertTrue(mode is org.oncraft.core.errors.Result.Success)
        assertEquals(
            org.oncraft.multiplayer.model.GameMode.SINGLE,
            (mode as org.oncraft.core.errors.Result.Success).value
        )
    }

    @Test
    fun `currentReturnsSingle`() = runBlocking {
        val engine = MultiplayerEngine("p1")
        val result = engine.startSingle("Alice")

        assertTrue(result is org.oncraft.core.errors.Result.Success)
        val state = (result as org.oncraft.core.errors.Result.Success).value
        assertTrue(state is MultiplayerState.Single)
        assertEquals(1, state.players.size)
        assertEquals("p1", state.players[0].id)
        assertEquals("Alice", state.players[0].name)
        assertTrue(state.players[0].isHost)
    }
}
