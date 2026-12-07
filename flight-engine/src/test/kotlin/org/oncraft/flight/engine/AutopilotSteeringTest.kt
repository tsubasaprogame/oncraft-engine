package org.oncraft.flight.engine

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.oncraft.entity.model.Coordinates
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import kotlin.math.sqrt

class AutopilotSteeringTest {

    private fun ship(
        x: Int, y: Int,
        vx: Float = 0f, vy: Float = 0f,
        targetX: Float, targetY: Float,
        speed: Int = 5
    ): ShipInSpace = ShipInSpace(
        shipId = "s1",
        ship = ShipInstance(id = "s1", templateId = "t", name = "test", speed = speed),
        coordinates = Coordinates(x, y),
        velocity = Velocity(vx.toDouble(), vy.toDouble()),
        heading = 0.0,
        controller = ControllerType.AI_PIRATE,
        faction = "test",
        targetFloatX = targetX,
        targetFloatY = targetY,
    )

    private val map = StarSystem(id = "sys", name = "Sys", width = 10000, height = 10000)
    private val engine = FlightEngine()

    /**
     * Симуляция: на каждом тике — autopilotTick (обновляет velocity) + tick (обновляет position).
     * autopilotTick НЕ меняет coordinates — это делает flightEngine.tick().
     */
    private fun simulate(start: ShipInSpace, ticks: Int): ShipInSpace {
        var s = start
        repeat(ticks) {
            s = engine.autopilotTick(s, map)
            val state = SystemState(systemId = "sys", ships = mapOf(s.shipId to s), tick = 0)
            val afterTick = engine.tick(state, map)
            s = afterTick.ships[s.shipId] ?: s
        }
        return s
    }

    private fun distToTarget(s: ShipInSpace): Double {
        val tx = s.targetFloatX ?: return 0.0
        val ty = s.targetFloatY ?: return 0.0
        val p = s.positionFloat
        val dx = (tx - p.first).toDouble()
        val dy = (ty - p.second).toDouble()
        return sqrt(dx * dx + dy * dy)
    }

    @Test
    fun `stationary ship reaches target ahead`() {
        // Стоит в (0,0), цель в (100,0). Должен ускориться и прилететь.
        val s = ship(x = 0, y = 0, targetX = 100f, targetY = 0f)
        val result = simulate(s, ticks = 500)
        assertTrue(distToTarget(result) <= 2.5, "expected arrival, got ${distToTarget(result)}")
        assertTrue(result.velocity.isStationary())
    }

    @Test
    fun `ship reverses direction without orbiting`() {
        // Летит на восток (vx=1), цель на СЕВЕР в 50 units.
        // Старая модель: 48 тиков поворот + орбита.
        // Steering: 2-3 тика на смену вектора.
        val s = ship(x = 0, y = 0, vx = 1f, vy = 0f, targetX = 0f, targetY = 50f)
        val result = simulate(s, ticks = 500)
        assertTrue(distToTarget(result) <= 2.5, "expected arrival, got ${distToTarget(result)}")
    }

    @Test
    fun `ship approaches target from behind without overshoot`() {
        // Летит от цели, догоняет.
        val s = ship(x = 0, y = 0, vx = -1f, vy = 0f, targetX = 50f, targetY = 0f)
        val result = simulate(s, ticks = 500)
        assertTrue(distToTarget(result) <= 2.5, "expected arrival, got ${distToTarget(result)}")
    }

    @Test
    fun `arrival takes reasonable ticks at 90 degrees`() {
        // С 90° поворотом + grip: ~30-40 тиков на разворот + ~100 на путь.
        // Не должно быть долгих орбит — < 300.
        val s = ship(x = 0, y = 0, vx = 1f, vy = 0f, targetX = 0f, targetY = 50f)
        var cur = s
        var ticks = 0
        while (ticks < 1000 && distToTarget(cur) > 2.5) {
            cur = engine.autopilotTick(cur, map)
            val state = SystemState(systemId = "sys", ships = mapOf(cur.shipId to cur), tick = 0)
            val afterTick = engine.tick(state, map)
            cur = afterTick.ships[cur.shipId] ?: cur
            ticks++
        }
        assertTrue(ticks < 300, "arrival took $ticks ticks (should be < 300)")
    }

    @Test
    fun `heading rotates gradually not instantly`() {
        // Проверка: heading не меняется скачком на >dynamic maxTurnRate.
        // При dist=50 turnBoost=3.0 → maxTurn = PI/48 × 3 = PI/16.
        val s = ship(x = 0, y = 0, vx = 1f, vy = 0f, targetX = 0f, targetY = 50f)
        val after = engine.autopilotTick(s, map)
        val delta = kotlin.math.abs(
            kotlin.math.atan2(
                kotlin.math.sin(after.heading - s.heading),
                kotlin.math.cos(after.heading - s.heading)
            )
        )
        val maxTurn = kotlin.math.PI / 16  // PI/48 × 3 (turnBoost at dist=50)
        assertTrue(delta <= maxTurn + 1e-6, "heading jumped $delta rad, max $maxTurn")
    }

    @Test
    fun `higher turn stat turns faster`() {
        val slow = ship(x = 0, y = 0, vx = 1f, vy = 0f, targetX = 0f, targetY = 50f, speed = 5)
            .let { it.copy(ship = it.ship.copy(turn = 0)) }
        val fast = slow.copy(ship = slow.ship.copy(turn = 4))
        val rSlow = engine.autopilotTick(slow, map)
        val rFast = engine.autopilotTick(fast, map)
        // fast повернулся больше за один тик
        assertTrue(
            kotlin.math.abs(rFast.heading - fast.heading) >
            kotlin.math.abs(rSlow.heading - slow.heading)
        )
    }

    @Test
    fun `deadzone stops at close range`() {
        // Цель в 1 unit — deadzone 2.0 должен сработать.
        val s = ship(x = 0, y = 0, targetX = 1f, targetY = 0f)
        val result = engine.autopilotTick(s, map)
        assertTrue(result.velocity.isStationary())
        assertNull(result.targetFloatX)
    }
}
