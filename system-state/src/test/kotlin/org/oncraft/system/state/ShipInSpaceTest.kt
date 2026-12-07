package org.oncraft.system.state

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.oncraft.entity.model.Coordinates
import org.oncraft.ship.model.ShipInstance

class ShipInSpaceTest {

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
    fun create_with_all_fields() {
        val ship = makeShipInstance()
        val coords = Coordinates(100, 200)
        val vel = Velocity(5.0, 3.0)
        val sis = ShipInSpace(
            shipId = "s1",
            ship = ship,
            coordinates = coords,
            velocity = vel,
            heading = Math.PI / 2,
            controller = ControllerType.AI_PIRATE,
            faction = "pirates",
            blueprintId = "pirate_raider",
            targetCoordinates = Coordinates(500, 500),
            targetShipId = "target-1"
        )
        assertEquals("s1", sis.shipId)
        assertEquals("test-ship", sis.ship.id)
        assertEquals(coords, sis.coordinates)
        assertEquals(vel, sis.velocity)
        assertEquals(Math.PI / 2, sis.heading, 0.0001)
        assertEquals(ControllerType.AI_PIRATE, sis.controller)
        assertEquals("pirates", sis.faction)
        assertEquals("pirate_raider", sis.blueprintId)
        assertEquals(Coordinates(500, 500), sis.targetCoordinates)
        assertEquals("target-1", sis.targetShipId)
    }

    @Test
    fun create_with_defaults() {
        val ship = makeShipInstance()
        val sis = ShipInSpace(
            shipId = "s1",
            ship = ship,
            coordinates = Coordinates(0, 0)
        )
        assertEquals(Velocity.ZERO, sis.velocity)
        assertEquals(0.0, sis.heading, 0.0001)
        assertEquals(ControllerType.PLAYER_MANUAL, sis.controller)
        assertNull(sis.faction)
        assertNull(sis.blueprintId)
        assertNull(sis.targetCoordinates)
        assertNull(sis.targetShipId)
    }

    @Test
    fun is_moving_true_when_velocity_not_zero() {
        val ship = makeShipInstance()
        val sis = ShipInSpace(
            shipId = "s1",
            ship = ship,
            coordinates = Coordinates(0, 0),
            velocity = Velocity(1.0, 0.0)
        )
        assertTrue(sis.isMoving)
    }

    @Test
    fun is_moving_false_when_velocity_zero() {
        val ship = makeShipInstance()
        val sis = ShipInSpace(
            shipId = "s1",
            ship = ship,
            coordinates = Coordinates(0, 0),
            velocity = Velocity.ZERO
        )
        assertFalse(sis.isMoving)
    }

    @Test
    fun speed_equals_velocity_magnitude() {
        val ship = makeShipInstance()
        val vel = Velocity(3.0, 4.0)
        val sis = ShipInSpace(
            shipId = "s1",
            ship = ship,
            coordinates = Coordinates(0, 0),
            velocity = vel
        )
        assertEquals(5.0, sis.speed, 0.0001)
    }

    @Test
    fun is_alive_from_ship() {
        val ship = makeShipInstance()
        val sis = ShipInSpace(
            shipId = "s1",
            ship = ship,
            coordinates = Coordinates(0, 0)
        )
        assertTrue(sis.isAlive)
    }

    @Test
    fun with_position_changes_coordinates() {
        val ship = makeShipInstance()
        val sis = ShipInSpace(
            shipId = "s1",
            ship = ship,
            coordinates = Coordinates(0, 0),
            velocity = Velocity(1.0, 1.0)
        )
        val newSis = sis.withPosition(Coordinates(100, 200))
        assertEquals(Coordinates(100, 200), newSis.coordinates)
        assertEquals(Coordinates(0, 0), sis.coordinates)
        assertEquals(Velocity(1.0, 1.0), newSis.velocity)
    }

    @Test
    fun with_velocity_changes_velocity() {
        val ship = makeShipInstance()
        val sis = ShipInSpace(
            shipId = "s1",
            ship = ship,
            coordinates = Coordinates(0, 0),
            velocity = Velocity.ZERO
        )
        val newSis = sis.withVelocity(Velocity(5.0, 3.0))
        assertEquals(Velocity(5.0, 3.0), newSis.velocity)
        assertEquals(Velocity.ZERO, sis.velocity)
    }

    @Test
    fun with_heading_changes_heading() {
        val ship = makeShipInstance()
        val sis = ShipInSpace(
            shipId = "s1",
            ship = ship,
            coordinates = Coordinates(0, 0),
            heading = 0.0
        )
        val newSis = sis.withHeading(Math.PI)
        assertEquals(Math.PI, newSis.heading, 0.0001)
        assertEquals(0.0, sis.heading, 0.0001)
    }

    @Test
    fun with_target_sets_target_coordinates() {
        val ship = makeShipInstance()
        val sis = ShipInSpace(
            shipId = "s1",
            ship = ship,
            coordinates = Coordinates(0, 0),
            targetCoordinates = null
        )
        val newSis = sis.withTarget(Coordinates(500, 500))
        assertEquals(Coordinates(500, 500), newSis.targetCoordinates)
        assertNull(sis.targetCoordinates)
    }

    @Test
    fun with_target_clears_target() {
        val ship = makeShipInstance()
        val sis = ShipInSpace(
            shipId = "s1",
            ship = ship,
            coordinates = Coordinates(0, 0),
            targetCoordinates = Coordinates(100, 100)
        )
        val newSis = sis.withTarget(null)
        assertNull(newSis.targetCoordinates)
        assertEquals(Coordinates(100, 100), sis.targetCoordinates)
    }

    @Test
    fun with_ship_replaces_ship() {
        val ship1 = makeShipInstance()
        val ship2 = ShipInstance(
            id = "other-ship",
            templateId = "other-template",
            name = "Other",
            hullHp = 200,
            maxHullHp = 200,
            shieldHp = 100,
            maxShieldHp = 100,
            fuel = 400.0,
            maxFuel = 400.0
        )
        val sis = ShipInSpace(
            shipId = "s1",
            ship = ship1,
            coordinates = Coordinates(0, 0)
        )
        val newSis = sis.withShip(ship2)
        assertEquals("other-ship", newSis.ship.id)
        assertEquals("test-ship", sis.ship.id)
    }
}
