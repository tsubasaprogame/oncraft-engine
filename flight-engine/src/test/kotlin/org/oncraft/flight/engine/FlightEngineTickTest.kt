package org.oncraft.flight.engine

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.ship.model.ShipInstance

class FlightEngineTickTest {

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

    private fun makeMap(width: Int = 1000, height: Int = 1000): StarSystem {
        return StarSystem(id = "sol", width = width, height = height)
    }

    private fun makeShipInSpace(
        shipId: String = "s1",
        x: Int = 100,
        y: Int = 100,
        vx: Double = 0.0,
        vy: Double = 0.0
    ): ShipInSpace {
        return ShipInSpace(
            shipId = shipId,
            ship = makeShipInstance(),
            coordinates = Coordinates(x, y),
            velocity = org.oncraft.system.state.Velocity(vx, vy),
            controller = ControllerType.PLAYER_MANUAL
        )
    }

    @Test
    fun tick_with_no_velocity_does_not_move() {
        val engine = FlightEngine()
        val ship = makeShipInSpace(vx = 0.0, vy = 0.0)
        val state = SystemState(systemId = "sol", ships = mapOf("s1" to ship))
        val map = makeMap()

        val newState = engine.tick(state, map)
        val movedShip = newState.findShip("s1")!!
        assertEquals(Coordinates(100, 100), movedShip.coordinates)
    }

    @Test
    fun tick_increases_state_tick() {
        val engine = FlightEngine()
        val ship = makeShipInSpace()
        val state = SystemState(systemId = "sol", ships = mapOf("s1" to ship), tick = 42)
        val map = makeMap()

        val newState = engine.tick(state, map)
        assertEquals(43, newState.tick)
    }

    @Test
    fun tick_with_velocity_moves_coordinates() {
        val engine = FlightEngine()
        val ship = makeShipInSpace(x = 100, y = 100, vx = 5.0, vy = 3.0)
        val state = SystemState(systemId = "sol", ships = mapOf("s1" to ship))
        val map = makeMap()

        val newState = engine.tick(state, map)
        val movedShip = newState.findShip("s1")!!
        assertEquals(Coordinates(105, 103), movedShip.coordinates)
    }

    @Test
    fun tick_allows_ship_beyond_boundaries() {
        val engine = FlightEngine()
        val ship = makeShipInSpace(x = 1000, y = 1000, vx = 10.0, vy = 10.0)
        val state = SystemState(systemId = "sol", ships = mapOf("s1" to ship))
        val map = makeMap(width = 1000, height = 1000)

        val newState = engine.tick(state, map)
        val movedShip = newState.findShip("s1")!!
        assertEquals(1010, movedShip.coordinates.x)
        assertEquals(1010, movedShip.coordinates.y)
    }

    @Test
    fun tick_allows_negative_coordinates() {
        val engine = FlightEngine()
        val ship = makeShipInSpace(x = -10, y = -10, vx = -5.0, vy = -5.0)
        val state = SystemState(systemId = "sol", ships = mapOf("s1" to ship))
        val map = makeMap(width = 1000, height = 1000)

        val newState = engine.tick(state, map)
        val movedShip = newState.findShip("s1")!!
        assertEquals(-15, movedShip.coordinates.x)
        assertEquals(-15, movedShip.coordinates.y)
    }

    @Test
    fun tick_with_multiple_ships_updates_all() {
        val engine = FlightEngine()
        val ship1 = makeShipInSpace("s1", x = 0, y = 0, vx = 10.0, vy = 0.0)
        val ship2 = makeShipInSpace("s2", x = 0, y = 0, vx = 0.0, vy = 20.0)
        val state = SystemState(
            systemId = "sol",
            ships = mapOf("s1" to ship1, "s2" to ship2)
        )
        val map = makeMap()

        val newState = engine.tick(state, map)
        assertEquals(Coordinates(10, 0), newState.findShip("s1")!!.coordinates)
        assertEquals(Coordinates(0, 20), newState.findShip("s2")!!.coordinates)
    }

    @Test
    fun tick_preserves_other_ship_data() {
        val engine = FlightEngine()
        val ship = makeShipInSpace(vx = 0.0, vy = 0.0)
        val state = SystemState(systemId = "sol", ships = mapOf("s1" to ship))
        val map = makeMap()

        val newState = engine.tick(state, map)
        val updatedShip = newState.findShip("s1")!!
        assertEquals(ship.controller, updatedShip.controller)
        assertEquals(ship.faction, updatedShip.faction)
        assertEquals(ship.velocity, updatedShip.velocity)
    }
}
