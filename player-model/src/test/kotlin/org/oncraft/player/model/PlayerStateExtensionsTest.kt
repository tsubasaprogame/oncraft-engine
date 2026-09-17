package org.oncraft.player.model

import org.oncraft.inventory.model.Inventory
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlayerStateExtensionsTest {

    private fun makeBaseState(): PlayerState.Active = PlayerState.Active(
        playerId = "test_player",
        name = "Ranger",
        credits = 1000L,
        inventory = Inventory.EMPTY,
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
    fun `withInventory replaces inventory and increases version`() {
        val state = makeBaseState()
        val newInv = Inventory.EMPTY.add(
            org.oncraft.item.model.ItemFactory.create("sword", count = 3)
        )
        val newState = state.withInventory(newInv)

        assertEquals(1, newState.inventory.size)
        assertEquals(1L, newState.version)
    }

    @Test
    fun `withReputation sets value`() {
        val state = makeBaseState()
        val newState = state.withReputation("pirates", 10)

        assertEquals(10, newState.reputation["pirates"])
        assertEquals(1L, newState.version)
    }

    @Test
    fun `withShip changes shipId`() {
        val state = makeBaseState()
        val newState = state.withShip("cruiser")

        assertEquals("cruiser", newState.shipId)
        assertEquals(1L, newState.version)
    }

    @Test
    fun `withLocale changes locale`() {
        val state = makeBaseState()
        val newState = state.withLocale("ru")

        assertEquals("ru", newState.locale)
        assertEquals(1L, newState.version)
    }

    @Test
    fun `nextVersion returns version + 1`() {
        val state = makeBaseState()
        val newState = state.nextVersion()

        assertEquals(1L, newState.version)
    }
}
