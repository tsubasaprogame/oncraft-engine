package org.oncraft.player.model

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlayerStateExtensionsTest {

    private fun makeBaseState(): PlayerState.Active = PlayerState.Active(
        playerId = "test_player",
        name = "Ranger",
        credits = 1000L,
        inventory = emptyMap(),
        reputation = emptyMap(),
        shipId = "starter_ship",
        version = 0L
    )

    @Test
    fun `withCredits changes credits and increases version`() {
        val state = makeBaseState()
        val newState = state.withCredits(2000L)

        assertEquals(2000L, newState.credits)
        assertEquals(1L, newState.version)
    }

    @Test
    fun `withItem adds new item`() {
        val state = makeBaseState()
        val newState = state.withItem("iron", 5)

        assertEquals(5, newState.inventory["iron"])
        assertEquals(1L, newState.version)
    }

    @Test
    fun `withItem with qty=0 removes item`() {
        val state = makeBaseState().withItem("iron", 5)
        val newState = state.withItem("iron", 0)

        assertTrue(newState.inventory.isEmpty())
        assertEquals(2L, newState.version)
    }

    @Test
    fun `withItem updates existing item`() {
        val state = makeBaseState().withItem("iron", 5)
        val newState = state.withItem("iron", 10)

        assertEquals(10, newState.inventory["iron"])
        assertEquals(2L, newState.version)
    }

    @Test
    fun `withReputation sets value`() {
        val state = makeBaseState()
        val newState = state.withReputation("pirates", 10)

        assertEquals(10, newState.reputation["pirates"])
        assertEquals(1L, newState.version)
    }

    @Test
    fun `nextVersion returns version + 1`() {
        val state = makeBaseState()
        val newState = state.nextVersion()

        assertEquals(1L, newState.version)
    }
}
