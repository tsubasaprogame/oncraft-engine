package org.oncraft.player.model

import org.oncraft.inventory.model.Inventory
import org.oncraft.ship.model.ShipInstance
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PlayerStateExtensionsTest {

    private fun makeBaseState(): PlayerState.Active = PlayerState.Active(
        playerId = "test_player",
        name = "Ranger",
        credits = 1000L,
        inventory = Inventory.EMPTY,
        reputation = emptyMap(),
        ship = null,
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
    fun `withShip changes ship`() {
        val state = makeBaseState()
        val ship = ShipInstance(
            id = "s1",
            templateId = "cruiser",
            name = "Cruiser",
            hullHp = 150,
            maxHullHp = 150,
            shieldHp = 75,
            maxShieldHp = 75,
            fuel = 30.0,
            maxFuel = 30.0
        )
        val newState = state.withShip(ship)

        assertEquals(ship, newState.ship)
        assertEquals(1L, newState.version)
    }

    @Test
    fun `withShip null`() {
        val ship = ShipInstance(
            id = "s1",
            templateId = "cruiser",
            name = "Cruiser",
            hullHp = 150,
            maxHullHp = 150,
            shieldHp = 75,
            maxShieldHp = 75,
            fuel = 30.0,
            maxFuel = 30.0
        )
        val state = makeBaseState().withShip(ship)
        val newState = state.withShip(null)

        assertEquals(null, newState.ship)
        assertEquals(2L, newState.version)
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

    @Test
    fun `withBrokenRefs sets broken references`() {
        val state = makeBaseState()
        val refs = listOf("mission_001", "blueprint_002")
        val newState = state.withBrokenRefs(refs)

        assertEquals(refs, newState.brokenRefs)
        assertEquals(1L, newState.version)
    }

    @Test
    fun `withBrokenRefs empty list`() {
        val state = makeBaseState().withBrokenRefs(listOf("old_ref"))
        val newState = state.withBrokenRefs(emptyList())

        assertEquals(emptyList<String>(), newState.brokenRefs)
        assertEquals(2L, newState.version)
    }

    @Test
    fun `withBrokenRefs preserves other fields`() {
        val state = makeBaseState().withShip(
            ShipInstance(
                id = "s1",
                templateId = "cruiser",
                name = "Cruiser",
                hullHp = 150,
                maxHullHp = 150,
                shieldHp = 75,
                maxShieldHp = 75,
                fuel = 30.0,
                maxFuel = 30.0
            )
        )
        val newState = state.withBrokenRefs(listOf("ref_1"))

        assertEquals(listOf("ref_1"), newState.brokenRefs)
        assertEquals("test_player", newState.playerId)
        assertEquals("Ranger", newState.name)
        assertEquals(1000L, newState.credits)
        assertNotNull(newState.ship)
    }
}
