package org.oncraft.flight.engine

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.GridNavigator
import org.oncraft.space.model.Planet
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import org.oncraft.ship.model.ShipInstance

class FlightEngineAutopilotTest {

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

    private fun makeMap(): StarSystem {
        return StarSystem(id = "sol")
    }

    private fun makeShipInSpace(
        x: Int = 0,
        y: Int = 0,
        vx: Double = 0.0,
        vy: Double = 0.0,
        target: Coordinates? = null
    ): ShipInSpace {
        return ShipInSpace(
            shipId = "s1",
            ship = makeShipInstance(),
            coordinates = Coordinates(x, y),
            velocity = Velocity(vx, vy),
            controller = ControllerType.AI_CIVILIAN,
            targetCoordinates = target
        )
    }

    @Test
    fun set_autopilot_target_sets_target() {
        val engine = FlightEngine()
        val ship = makeShipInSpace()
        val target = Coordinates(500, 500)

        val newShip = engine.setAutopilotTarget(ship, target)
        assertEquals(target, newShip.targetCoordinates)
        assertNull(ship.targetCoordinates)
    }

    @Test
    fun autopilot_tick_with_reached_target_stops() {
        val engine = FlightEngine()
        val ship = makeShipInSpace(
            x = 100,
            y = 100,
            target = Coordinates(100, 100)
        )
        val map = makeMap()

        val newShip = engine.autopilotTick(ship, map)
        assertEquals(Velocity.ZERO, newShip.velocity)
        assertNull(newShip.targetCoordinates)
    }

    @Test
    fun autopilot_tick_without_target_is_noop() {
        val engine = FlightEngine()
        val ship = makeShipInSpace(
            vx = 5.0,
            vy = 3.0,
            target = null
        )
        val map = makeMap()

        val newShip = engine.autopilotTick(ship, map)
        assertEquals(5.0, newShip.velocity.vx, 0.0001)
        assertEquals(3.0, newShip.velocity.vy, 0.0001)
        assertNull(newShip.targetCoordinates)
    }

    @Test
    fun autopilot_tick_moves_toward_target() {
        val engine = FlightEngine()
        val ship = makeShipInSpace(
            x = 0,
            y = 0,
            vx = 0.0,
            vy = 0.0,
            target = Coordinates(100, 0)
        )
        val map = makeMap()

        val newShip = engine.autopilotTick(ship, map)
        // Should have some velocity toward the target
        assertTrue(newShip.velocity.vx > 0.0)
        // Target should still be set (not reached yet)
        assertNotNull(newShip.targetCoordinates)
    }

    @Test
    fun autopilot_tick_clears_target_when_reached() {
        val engine = FlightEngine()
        val ship = makeShipInSpace(
            x = 50,
            y = 50,
            target = Coordinates(50, 50)
        )
        val map = makeMap()

        val newShip = engine.autopilotTick(ship, map)
        assertNull(newShip.targetCoordinates)
        assertEquals(Velocity.ZERO, newShip.velocity)
    }

    @Test
    fun autopilot_tick_preserves_other_data() {
        val engine = FlightEngine()
        val ship = makeShipInSpace(
            x = 0,
            y = 0,
            vx = 0.0,
            vy = 0.0,
            target = Coordinates(100, 100)
        )
        val map = makeMap()

        val newShip = engine.autopilotTick(ship, map)
        assertEquals(ship.shipId, newShip.shipId)
        assertEquals(ship.faction, newShip.faction)
    }

    @Test
    fun autopilot_stops_at_target() {
        val map = StarSystem(
            id = "test", width = 1000, height = 1000,
            planets = listOf(
                Planet(id = "p1", coordinates = Coordinates(500, 500), radius = 50)
            )
        )
        val engine = FlightEngine()
        var ship = ShipInSpace(
            shipId = "s1",
            ship = ShipInstance(
                id = "s1", templateId = "scout", name = "Test",
                hullHp = 100, maxHullHp = 100,
                shieldHp = 50, maxShieldHp = 50,
                fuel = 20.0, maxFuel = 20.0,
                cargoCapacity = 10, speed = 5
            ),
            coordinates = Coordinates(950, 500),
            velocity = Velocity.ZERO,
            heading = 0.0,
            controller = ControllerType.PLAYER_AUTOPILOT,
            targetCoordinates = Coordinates(500, 500)
        )

        repeat(2000) {
            ship = engine.autopilotTick(ship, map)
            val state = SystemState("test", mapOf("s1" to ship))
            val newState = engine.tick(state, map)
            ship = newState.findShip("s1")!!
        }

        val finalDist = GridNavigator.distance(ship.coordinates, Coordinates(500, 500))
        assertTrue(
            finalDist < 10.0,
            "Ship should stop within 10 units, got $finalDist at ${ship.coordinates}"
        )
        assertTrue(
            ship.velocity.isStationary(),
            "Ship should be stopped, velocity=${ship.velocity}"
        )
    }

    @Test
    fun `velocity direction converges to target over ticks not instantly`() {
        // TD-82: velocity меняется постепенно (steering limited by maxAccel).
        // Heading теперь производный от velocity, поэтому проверяем velocity direction.
        val engine = FlightEngine()
        // Цель СЗАДИ (180°) — требует смены вектора velocity.
        var ship = makeShipInSpace(x = 0, y = 0, target = Coordinates(-100, 0))
        val map = makeMap()

        val startVx = ship.velocity.vx
        // Один тик — velocity изменилась не полностью (ограничение maxAccel=0.8).
        ship = engine.autopilotTick(ship, map)
        val afterOneVx = ship.velocity.vx
        // vx не должен сразу стать -maxSpeed — steering ограничен maxAccel.
        assertTrue(
            kotlin.math.abs(afterOneVx - startVx) < 0.9,
            "One tick velocity must NOT fully reverse. vx went $startVx -> $afterOneVx"
        )

        // За много тиков velocity сойдётся к направлению на цель (-X).
        ship = makeShipInSpace(x = 0, y = 0, target = Coordinates(-100, 0))
        var ticks = 0
        while (ticks < 200 && ship.velocity.vx > -0.9) {
            ship = engine.autopilotTick(ship, map)
            ticks++
        }
        assertTrue(ticks < 200, "Velocity should converge to -X within 200 ticks (took $ticks, vx=${ship.velocity.vx})")
    }

    @Test
    fun `ship stops straight when heading is aligned`() {
        // TD-79b phase 2.1 (arrival mode): при малом угле heading к цели
        // корабль тормозит прямо и останавливается за N тиков.
        val engine = FlightEngine()
        var ship = makeShipInSpace(x = 0, y = 0, vx = 0.0, vy = 0.0, target = Coordinates(20, 0))
        val map = makeMap()

        var ticks = 0
        var st = SystemState(systemId = "sol", ships = mapOf(ship.shipId to ship))
        while (ticks < 200 && st.findShip(ship.shipId)?.targetCoordinates != null) {
            val s0 = st.findShip(ship.shipId)!!
            val steered = engine.autopilotTick(s0, map)
            st = engine.tick(st.copy(ships = st.ships + (steered.shipId to steered)), map)
            ticks++
        }
        ship = st.findShip(ship.shipId)!!

        assertTrue(ticks < 200, "Ship must reach and stop at target (took $ticks ticks), coords=${ship.coordinates}")
        assertEquals(Velocity.ZERO, ship.velocity, "Ship must stop (velocity zero)")
    }

    @Test
    fun `ship heading stays aligned while approaching target`() {
        // Цель точно впереди (angle = 0) → heading не должен менять направление.
        val engine = FlightEngine()
        var ship = makeShipInSpace(x = 0, y = 0, target = Coordinates(200, 0))
        val map = makeMap()

        repeat(20) {
            ship = engine.autopilotTick(ship, map)
            assertEquals(0.0, ship.heading, 0.01, "Heading must stay aligned to +X")
        }
    }

    @Test
    fun `velocity accumulates along heading not rebuilt from target direction`() {
        // TD-79b phase 2: velocity накапливается ВДОЛЬ heading.
        // При старте с velocity, направленной В СТОРОНУ от цели, корабль
        // не должен мгновенно перестроить вектор к цели — сначала разворачивается.
        val engine = FlightEngine()
        var ship = makeShipInSpace(x = 100, y = 0, vx = 1.0, vy = 0.0, target = Coordinates(50, 0))
        val map = makeMap()

        // После одного тика vx остаётся положительной (инерция вправо),
        // а не мгновенно становится отрицательной (к цели слева).
        ship = engine.autopilotTick(ship, map)
        assertTrue(
            ship.velocity.vx > 0.0,
            "Velocity must conserve inertia (not teleport toward target). vx=${ship.velocity.vx}"
        )
    }
}
