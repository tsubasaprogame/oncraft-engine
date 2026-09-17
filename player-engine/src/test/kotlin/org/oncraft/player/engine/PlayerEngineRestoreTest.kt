package org.oncraft.player.engine

import kotlinx.coroutines.runBlocking
import org.oncraft.inventory.model.Inventory
import org.oncraft.player.model.PlayerState
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlayerEngineRestoreTest {

    @Test
    fun `restore with same playerId succeeds`() = runBlocking {
        val engine = makeEngine()
        val currentState = engine.current().getOrThrow()
        val newState = PlayerState.Active(
            playerId = "test_player",
            name = currentState.name,
            credits = currentState.credits,
            inventory = currentState.inventory,
            reputation = currentState.reputation,
            shipId = currentState.shipId,
            version = 99L
        )
        val result = engine.restore(newState)

        assertTrue(result.isSuccess())
        assertEquals(99L, result.getOrThrow().version)
    }

    @Test
    fun `restore with different playerId fails`() = runBlocking {
        val engine = makeEngine()
        val otherState = PlayerState.Active(
            playerId = "other_player",
            name = "Other",
            credits = 0L,
            inventory = Inventory.EMPTY,
            reputation = emptyMap(),
            shipId = "other",
            version = 0L
        )
        val result = engine.restore(otherState)

        assertTrue(result.isFailure())
    }
}
