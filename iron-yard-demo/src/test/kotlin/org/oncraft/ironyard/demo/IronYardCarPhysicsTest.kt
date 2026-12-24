package org.oncraft.ironyard.demo

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Vehicle dynamics, collision slide and wreck-physics regression tests.
 *
 * Isolated tests call `solve`/`drive` directly on a prop-free car subset so no
 * barrel blast or AI decision pollutes rigid-body assertions.
 */
class IronYardCarPhysicsTest {
    private fun isolatedArena(vararg keepCars: IronYardCar): IronYardSimulation {
        val sim = IronYardSimulation()
        sim.reset(false, false)
        val keep = keepCars.toSet()
        for (c in sim.cars) c.active = c in keep
        sim.props.live.clear()
        sim.props.bits.clear()
        sim.props.fams.clear()
        sim.props.blasts.clear()
        sim.props.slicks.clear()
        sim.props.loose.clear()
        return sim
    }

    @Test
    fun `dead wreck rolls forward freely stops cleanly and never steers from bent suspension`() {
        val sim = IronYardSimulation()
        val car = sim.cars[sim.sel]
        sim.setState(IronYardSimulation.State.PAUSED)
        car.hp = 0.0
        car.yaw = 0.0
        car.x = 0.0
        car.z = 0.0
        car.vx = 0.0
        car.vz = 500.0
        car.turn = 0.0
        car.susp["FL"] = 2.5 // huge bent front-left suspension pull
        car.susp["FR"] = 0.0

        var distance = 0.0
        var prevX = car.x
        var prevZ = car.z
        repeat(120) {
            sim.drive(car, 1.0 / 120.0)
            distance += hypot(car.x - prevX, car.z - prevZ)
            prevX = car.x; prevZ = car.z
        }
        // Old model (`2.1` linear damping) traveled only ~206 units in 1s.
        assertTrue(distance > 350.0, "dead wreck on rolling wheels must travel well, got $distance units in 1s")
        assertTrue(abs(car.yaw) < 1e-6, "wreck without impact torque must not yaw from steering pull, got yaw=${car.yaw}")

        // Continued coasting must come to an exact rest via Coulomb rolling floor (no eternal creep).
        repeat(720) { sim.drive(car, 1.0 / 120.0) }
        assertEquals(0.0, car.vx, 1e-9)
        assertEquals(0.0, car.vz, 1e-9)
    }

    @Test
    fun `passive side slide uses Coulomb capped friction and travels further than pure exponential wipe`() {
        val sim = isolatedArena()
        val car = sim.cars[sim.sel]
        sim.setState(IronYardSimulation.State.PAUSED)
        car.hp = 100.0
        car.yaw = 0.0
        car.x = 0.0
        car.z = 0.0
        car.vx = 500.0
        car.vz = 0.0

        var distance = 0.0
        var prevVx = car.vx
        repeat(120) {
            sim.drive(car, 1.0 / 120.0)
            distance += abs(car.vx) / 120.0
            assertTrue(car.vx in 0.0..prevVx + 1e-6, "lateral velocity without side force must not reverse or grow")
            prevVx = car.vx
        }
        assertTrue(distance > 120.0, "live car punted sideways at 500 u/s must skid >120 units (was ~84), got $distance")
        assertTrue(abs(car.vx) < 10.0, "lateral slide must mostly dissipate within 1s, got ${car.vx}")
    }

    @Test
    fun `plowing a dead wreck with W keeps pushing it forward instead of bouncing player backward`() {
        val sim = isolatedArena()
        val player = sim.cars[sim.sel]
        val wreck = sim.cars.first { it !== player }
        // Re-enable only player + wreck in isolated sim.
        for (c in sim.cars) c.active = c === player || c === wreck
        sim.props.live.clear()
        sim.props.bits.clear()
        sim.setState(IronYardSimulation.State.PLAYING)
        sim.ready = 0.0
        player.hp = 100.0
        player.x = 0.0; player.z = 0.0; player.yaw = 0.0; player.vx = 0.0; player.vz = 400.0
        wreck.hp = 0.0
        wreck.x = 0.0; wreck.z = 320.0; wreck.yaw = 0.0; wreck.vx = 0.0; wreck.vz = 0.0

        sim.keyDown("KeyW", false)
        repeat(120) { sim.solve(1.0 / 120.0) }
        assertTrue(wreck.z - 320.0 > 250.0, "wreck must be shoved forward by the plow (moved ${wreck.z - 320.0})")
        assertTrue(player.vz > 150.0, "player holding W must keep driving forward, not rebound off wreck (vz=${player.vz})")
        assertTrue(player.hp > 60.0, "plowing an already dead wreck should not cost the player heavy HP")
    }

    @Test
    fun `wreck sliding sideways on asphalt lays skid marks`() {
        val sim = isolatedArena()
        val wreck = sim.cars[sim.sel]
        wreck.active = true
        sim.setState(IronYardSimulation.State.PLAYING)
        sim.dry = false
        wreck.hp = 0.0
        wreck.x = -600.0; wreck.z = 0.0; wreck.yaw = 0.0
        wreck.vx = 480.0; wreck.vz = 0.0

        repeat(90) {
            sim.solve(1.0 / 120.0)
            if (it % 2 == 0) sim.trace()
        }
        assertTrue(wreck.skid, "fast sideways-sliding wreck must flag skid")
        assertTrue(sim.marks.any { it != 0f }, "wreck skid must write non-zero brake-trail quads")
    }

    @Test
    fun `cars wedged and pushed against arena wall never end solve outside boundary`() {
        val sim = isolatedArena()
        val player = sim.cars[sim.sel]
        val b = sim.cars.first { it !== player }
        for (c in sim.cars) c.active = c === player || c === b
        sim.setState(IronYardSimulation.State.PLAYING)
        sim.ready = 0.0
        // Both cars overlap radially near the north wall with player shoving outward.
        player.x = 0.0; player.z = 1015.0; player.yaw = 0.0
        b.x = 12.0; b.z = 1025.0; b.yaw = 0.2
        sim.keyDown("KeyW", false)
        repeat(240) { tick ->
            sim.solve(1.0 / 120.0)
            for (c in listOf(player, b)) {
                c.hull = sim.outline(c)
                val maxR = c.hull.maxOf { hypot(c.x + it[0], c.z + it[1]) }
                assertTrue(maxR <= 1148.0 + 1e-6, "car hull outside wall at tick $tick: maxR=$maxR")
            }
        }
    }

    @Test
    fun `crash bench 81 contacts remain intact after driving changes`() {
        val sim = IronYardSimulation()
        assertTrue(sim.bench(false).isEmpty(), "crash bench 81 contacts must all pass")
        assertEquals(81, sim.labPass)
    }
}
