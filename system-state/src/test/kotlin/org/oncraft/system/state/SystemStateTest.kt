package org.oncraft.system.state

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.oncraft.entity.model.Coordinates
import org.oncraft.ship.model.ShipInstance

class SystemStateTest {

    private fun makeShipInstance(): ShipInstance {
        return ShipInstance(
            id = "test-ship",
            templateId = "test-template",
            name = "Test Ship",
            hullHp = 100,
            maxHullHp = 100,
            shieldHp = 50,
            maxShieldHp = 50,
            fuel = 200.0,
            maxFuel = 200.0
        )
    }

    @Test
    fun create_with_system_id() {
        val ss = SystemState(systemId = "sol")
        assertEquals("sol", ss.systemId)
        assertTrue(ss.ships.isEmpty())
        assertEquals(0, ss.tick)
        assertTrue(ss.paused)
    }

    @Test
    fun create_with_ships() {
        val ship = makeShipInstance()
        val sis = ShipInSpace(
            shipId = "s1",
            ship = ship,
            coordinates = Coordinates(100, 200)
        )
        val ss = SystemState(
            systemId = "sol",
            ships = mapOf("s1" to sis),
            tick = 42,
            paused = false
        )
        assertEquals("sol", ss.systemId)
        assertEquals(1, ss.shipCount)
        assertEquals(42, ss.tick)
        assertFalse(ss.paused)
    }

    @Test
    fun blank_system_id_throws() {
        assertThrows(IllegalArgumentException::class.java) {
            SystemState(systemId = "")
        }
    }

    @Test
    fun blank_system_id_with_spaces_throws() {
        assertThrows(IllegalArgumentException::class.java) {
            SystemState(systemId = "   ")
        }
    }

    @Test
    fun find_ship_by_existing_id() {
        val ship = makeShipInstance()
        val sis = ShipInSpace(
            shipId = "s1",
            ship = ship,
            coordinates = Coordinates(100, 200)
        )
        val ss = SystemState(systemId = "sol", ships = mapOf("s1" to sis))
        val found = ss.findShip("s1")
        assertNotNull(found)
        assertEquals("s1", found!!.shipId)
    }

    @Test
    fun find_ship_by_unknown_id_returns_null() {
        val ss = SystemState(systemId = "sol")
        assertNull(ss.findShip("unknown"))
    }

    @Test
    fun ships_by_faction_filters() {
        val ship1 = makeShipInstance()
        val ship2 = makeShipInstance()
        val sis1 = ShipInSpace("s1", ship1, Coordinates(0, 0), faction = "pirates")
        val sis2 = ShipInSpace("s2", ship2, Coordinates(1, 1), faction = "traders")
        val sis3 = ShipInSpace("s3", ship1, Coordinates(2, 2), faction = "pirates")
        val ss = SystemState(systemId = "sol", ships = mapOf("s1" to sis1, "s2" to sis2, "s3" to sis3))
        val pirates = ss.shipsByFaction("pirates")
        assertEquals(2, pirates.size)
        assertTrue(pirates.all { it.faction == "pirates" })
    }

    @Test
    fun ships_by_faction_empty_result() {
        val ship = makeShipInstance()
        val sis = ShipInSpace("s1", ship, Coordinates(0, 0), faction = "pirates")
        val ss = SystemState(systemId = "sol", ships = mapOf("s1" to sis))
        assertTrue(ss.shipsByFaction("traders").isEmpty())
    }

    @Test
    fun ships_by_controller_filters() {
        val ship = makeShipInstance()
        val sis1 = ShipInSpace("s1", ship, Coordinates(0, 0), controller = ControllerType.AI_PIRATE)
        val sis2 = ShipInSpace("s2", ship, Coordinates(1, 1), controller = ControllerType.AI_TRADER)
        val sis3 = ShipInSpace("s3", ship, Coordinates(2, 2), controller = ControllerType.AI_PIRATE)
        val ss = SystemState(systemId = "sol", ships = mapOf("s1" to sis1, "s2" to sis2, "s3" to sis3))
        val pirates = ss.shipsByController(ControllerType.AI_PIRATE)
        assertEquals(2, pirates.size)
    }

    @Test
    fun with_ship_adds_ship() {
        val ship = makeShipInstance()
        val sis = ShipInSpace("s1", ship, Coordinates(0, 0))
        val ss = SystemState(systemId = "sol")
        val newSs = ss.withShip(sis)
        assertEquals(1, newSs.shipCount)
        assertEquals(0, ss.shipCount)
    }

    @Test
    fun with_ship_replaces_existing() {
        val ship1 = makeShipInstance()
        val ship2 = makeShipInstance()
        val sis1 = ShipInSpace("s1", ship1, Coordinates(0, 0))
        val sis2 = ShipInSpace("s1", ship2, Coordinates(100, 100))
        val ss = SystemState(systemId = "sol", ships = mapOf("s1" to sis1))
        val newSs = ss.withShip(sis2)
        assertEquals(1, newSs.shipCount)
        assertEquals(Coordinates(100, 100), newSs.findShip("s1")!!.coordinates)
    }

    @Test
    fun without_ship_removes() {
        val ship = makeShipInstance()
        val sis1 = ShipInSpace("s1", ship, Coordinates(0, 0))
        val sis2 = ShipInSpace("s2", ship, Coordinates(1, 1))
        val ss = SystemState(systemId = "sol", ships = mapOf("s1" to sis1, "s2" to sis2))
        val newSs = ss.withoutShip("s1")
        assertEquals(1, newSs.shipCount)
        assertNull(newSs.findShip("s1"))
        assertNotNull(newSs.findShip("s2"))
    }

    @Test
    fun without_ship_unknown_does_not_throw() {
        val ss = SystemState(systemId = "sol")
        val newSs = ss.withoutShip("unknown")
        assertEquals(0, newSs.shipCount)
    }

    @Test
    fun advance_tick_increases() {
        val ss = SystemState(systemId = "sol", tick = 100)
        val newSs = ss.advanceTick()
        assertEquals(101, newSs.tick)
        assertEquals(100, ss.tick)
    }

    @Test
    fun alive_ships_filters_dead() {
        val ship1 = makeShipInstance()
        val ship2 = makeShipInstance()
        val sis1 = ShipInSpace("s1", ship1, Coordinates(0, 0))
        val deadShip = ShipInstance(
            id = "dead-ship",
            templateId = "dead-template",
            name = "Dead",
            hullHp = 0,
            maxHullHp = 100,
            shieldHp = 0,
            maxShieldHp = 50,
            fuel = 0.0,
            maxFuel = 200.0
        )
        val sis2 = ShipInSpace("s2", deadShip, Coordinates(1, 1))
        val ss = SystemState(systemId = "sol", ships = mapOf("s1" to sis1, "s2" to sis2))
        val alive = ss.aliveShips()
        assertEquals(1, alive.size)
        assertEquals("s1", alive[0].shipId)
    }

    @Test
    fun alive_ships_all_alive() {
        val ship = makeShipInstance()
        val sis1 = ShipInSpace("s1", ship, Coordinates(0, 0))
        val sis2 = ShipInSpace("s2", ship, Coordinates(1, 1))
        val ss = SystemState(systemId = "sol", ships = mapOf("s1" to sis1, "s2" to sis2))
        val alive = ss.aliveShips()
        assertEquals(2, alive.size)
    }

    @Test
    fun ships_near_finds_in_radius() {
        val ship = makeShipInstance()
        val sis1 = ShipInSpace("s1", ship, Coordinates(10, 10))
        val sis2 = ShipInSpace("s2", ship, Coordinates(100, 100))
        val ss = SystemState(systemId = "sol", ships = mapOf("s1" to sis1, "s2" to sis2))
        val near = ss.shipsNear(Coordinates(10, 10), 50)
        assertEquals(1, near.size)
        assertEquals("s1", near[0].shipId)
    }

    @Test
    fun ships_near_finds_multiple() {
        val ship = makeShipInstance()
        val sis1 = ShipInSpace("s1", ship, Coordinates(0, 0))
        val sis2 = ShipInSpace("s2", ship, Coordinates(10, 0))
        val sis3 = ShipInSpace("s3", ship, Coordinates(0, 10))
        val ss = SystemState(systemId = "sol", ships = mapOf("s1" to sis1, "s2" to sis2, "s3" to sis3))
        val near = ss.shipsNear(Coordinates(0, 0), 20)
        assertEquals(3, near.size)
    }

    @Test
    fun ships_near_finds_none() {
        val ship = makeShipInstance()
        val sis = ShipInSpace("s1", ship, Coordinates(1000, 1000))
        val ss = SystemState(systemId = "sol", ships = mapOf("s1" to sis))
        val near = ss.shipsNear(Coordinates(0, 0), 10)
        assertTrue(near.isEmpty())
    }

    @Test
    fun ship_count_returns_correct() {
        val ship = makeShipInstance()
        val ss = SystemState(systemId = "sol")
        assertEquals(0, ss.shipCount)
        val sis = ShipInSpace("s1", ship, Coordinates(0, 0))
        val ss2 = ss.withShip(sis)
        assertEquals(1, ss2.shipCount)
    }

    @Test
    fun empty_returns_true_for_empty() {
        val ss = SystemState(systemId = "sol")
        assertTrue(ss.isEmpty)
    }

    @Test
    fun empty_returns_false_for_non_empty() {
        val ship = makeShipInstance()
        val sis = ShipInSpace("s1", ship, Coordinates(0, 0))
        val ss = SystemState(systemId = "sol", ships = mapOf("s1" to sis))
        assertFalse(ss.isEmpty)
    }
}
