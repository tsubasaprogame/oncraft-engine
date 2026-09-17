package org.oncraft.flight.engine

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.oncraft.entity.model.Coordinates
import org.oncraft.grid.model.SystemMap
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.ship.model.ShipInstance

class FlightEngineCommandTest {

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

    private fun makeMap(): SystemMap {
        return SystemMap(systemId = "sol")
    }

    private fun makeShipInSpace(
        x: Int = 0,
        y: Int = 0,
        vx: Double = 0.0,
        vy: Double = 0.0,
        heading: Double = 0.0
    ): ShipInSpace {
        return ShipInSpace(
            shipId = "s1",
            ship = makeShipInstance(),
            coordinates = Coordinates(x, y),
            velocity = org.oncraft.system.state.Velocity(vx, vy),
            heading = heading,
            controller = ControllerType.PLAYER_MANUAL
        )
    }

    @Test
    fun apply_command_with_thrust_changes_velocity() {
        val engine = FlightEngine()
        val ship = makeShipInSpace(vx = 0.0, vy = 0.0, heading = 0.0)
        val map = makeMap()
        val command = ShipCommand.FULL_THRUST

        val newShip = engine.applyCommand(ship, command, map)
        assertTrue(newShip.velocity.vx > 0.0)
        assertEquals(0.0, newShip.velocity.vy, 0.0001)
    }

    @Test
    fun apply_command_with_thrust_zero_does_not_change_velocity() {
        val engine = FlightEngine()
        val ship = makeShipInSpace(vx = 5.0, vy = 3.0)
        val map = makeMap()
        val command = ShipCommand(thrust = 0.0, turn = 0.0)

        val newShip = engine.applyCommand(ship, command, map)
        assertEquals(5.0, newShip.velocity.vx, 0.0001)
        assertEquals(3.0, newShip.velocity.vy, 0.0001)
    }

    @Test
    fun apply_command_with_turn_changes_heading() {
        val engine = FlightEngine()
        val ship = makeShipInSpace(heading = 0.0)
        val map = makeMap()
        val command = ShipCommand(thrust = 0.0, turn = 1.0)

        val newShip = engine.applyCommand(ship, command, map)
        assertTrue(newShip.heading > 0.0)
    }

    @Test
    fun apply_command_with_turn_zero_does_not_change_heading() {
        val engine = FlightEngine()
        val ship = makeShipInSpace(heading = Math.PI / 4)
        val map = makeMap()
        val command = ShipCommand(thrust = 0.0, turn = 0.0)

        val newShip = engine.applyCommand(ship, command, map)
        assertEquals(Math.PI / 4, newShip.heading, 0.0001)
    }

    @Test
    fun apply_command_with_negative_turn() {
        val engine = FlightEngine()
        val ship = makeShipInSpace(heading = 0.0)
        val map = makeMap()
        val command = ShipCommand(thrust = 0.0, turn = -1.0)

        val newShip = engine.applyCommand(ship, command, map)
        assertTrue(newShip.heading < 0.0)
    }

    @Test
    fun apply_command_preserves_coordinates() {
        val engine = FlightEngine()
        val ship = makeShipInSpace(x = 100, y = 200)
        val map = makeMap()
        val command = ShipCommand.FULL_THRUST

        val newShip = engine.applyCommand(ship, command, map)
        assertEquals(Coordinates(100, 200), newShip.coordinates)
    }

    @Test
    fun apply_command_is_immutable() {
        val engine = FlightEngine()
        val ship = makeShipInSpace()
        val map = makeMap()
        val command = ShipCommand.FULL_THRUST

        val newShip = engine.applyCommand(ship, command, map)
        assertEquals(0.0, ship.velocity.vx)
        assertEquals(0.0, ship.velocity.vy)
        assertTrue(newShip.velocity.vx > 0.0)
    }

    @Test
    fun apply_command_with_combined_thrust_and_turn() {
        val engine = FlightEngine()
        val ship = makeShipInSpace(heading = 0.0, vx = 0.0, vy = 0.0)
        val map = makeMap()
        val command = ShipCommand(thrust = 0.5, turn = 0.5)

        val newShip = engine.applyCommand(ship, command, map)
        assertTrue(newShip.velocity.vx > 0.0)
        assertTrue(newShip.velocity.vy > 0.0)
        assertTrue(newShip.heading > 0.0)
    }
}
