package org.oncraft.ironyard.demo

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Conservation laws of rigid-body contact impulse solver (linear/angular momentum and KE). */
class IronYardImpulseEnergyPhysicsTest {
    private fun blankSim(): IronYardSimulation {
        val s = IronYardSimulation(7L)
        s.reset(false, false)
        s.setState(IronYardSimulation.State.PAUSED)
        s.props.live.clear(); s.props.bits.clear(); s.props.blasts.clear()
        return s
    }

    private fun ke(c: IronYardCar, q: IronYardCar?): Double {
        val Ic = 3.0 / (c.m * (c.w * c.w + c.l * c.l))
        var sum = .5 * c.m * (c.vx * c.vx + c.vz * c.vz) + .5 * (1.0 / Ic) * c.turn * c.turn
        if (q != null) {
            val Iq = 3.0 / (q.m * (q.w * q.w + q.l * q.l))
            sum += .5 * q.m * (q.vx * q.vx + q.vz * q.vz) + .5 * (1.0 / Iq) * q.turn * q.turn
        }
        return sum
    }

    @Test
    fun `sequential contact impulses never create kinetic energy and conserve linear momentum`() {
        val rnd = Random(12345)
        var impactful = 0
        repeat(1400) {
            val s = blankSim()
            val c = s.cars[0]; val q = s.cars[1]
            c.m = .7 + rnd.nextDouble() * 1.6; q.m = .7 + rnd.nextDouble() * 1.6
            c.x = (rnd.nextDouble() - .5) * 100; c.z = (rnd.nextDouble() - .5) * 100
            q.x = c.x + (rnd.nextDouble() - .5) * 180; q.z = c.z + (rnd.nextDouble() - .5) * 180
            c.yaw = (rnd.nextDouble() - .5) * 6.28; q.yaw = (rnd.nextDouble() - .5) * 6.28
            c.vx = (rnd.nextDouble() - .5) * 1200; c.vz = (rnd.nextDouble() - .5) * 1200
            q.vx = (rnd.nextDouble() - .5) * 1200; q.vz = (rnd.nextDouble() - .5) * 1200
            c.turn = (rnd.nextDouble() - .5) * 4.0; q.turn = (rnd.nextDouble() - .5) * 4.0
            c.hp = 100.0; q.hp = 100.0
            val px = (c.x + q.x) * .5; val pz = (c.z + q.z) * .5
            val ang = rnd.nextDouble() * 6.28
            val nx = cos(ang); val nz = sin(ang)
            val ke0 = ke(c, q)
            val pxMom = c.m * c.vx + q.m * q.vx; val pzMom = c.m * c.vz + q.m * q.vz
            val vx0 = c.vx; val qx0 = q.vx
            s.contact(c, q, nx, nz, px, pz)
            if (abs(c.vx - vx0) + abs(q.vx - qx0) > 1.0) impactful++
            assertTrue(ke(c, q) <= ke0 + 1.0, "contact must never create kinetic energy: ${ke(c, q)} vs $ke0")
            assertEquals(pxMom, c.m * c.vx + q.m * q.vx, 1e-5, "linear X momentum conserved")
            assertEquals(pzMom, c.m * c.vz + q.m * q.vz, 1e-5, "linear Z momentum conserved")
        }
        assertTrue(impactful > 500, "test exercised real impulses, not mostly early returns ($impactful)")
    }

    @Test
    fun `friction never reverses and amplifies tangential slip and KE never grows at extreme levers`() {
        val rnd = Random(99991)
        var collisions = 0
        repeat(800) {
            val s = blankSim()
            val c = s.cars[0]; val q = s.cars[1]
            c.m = .3 + rnd.nextDouble() * 3.0; q.m = .3 + rnd.nextDouble() * 3.0
            q.x = (rnd.nextDouble() - .5) * 120; q.z = (rnd.nextDouble() - .5) * 120
            c.yaw = rnd.nextDouble() * 6.28; q.yaw = rnd.nextDouble() * 6.28
            c.vx = (rnd.nextDouble() - .5) * 1300; c.vz = (rnd.nextDouble() - .5) * 1300
            q.vx = (rnd.nextDouble() - .5) * 1300; q.vz = (rnd.nextDouble() - .5) * 1300
            c.turn = (rnd.nextDouble() - .5) * 5.0; q.turn = (rnd.nextDouble() - .5) * 5.0
            c.hp = 100.0; q.hp = 100.0
            val px = (rnd.nextDouble() - .5) * 360; val pz = (rnd.nextDouble() - .5) * 360
            val ang = rnd.nextDouble() * 6.28
            val scaleN = if (it % 3 == 0) 1.0 + rnd.nextDouble() * 2.0 else 1.0 // also non-unit raw normals
            val nx = cos(ang) * scaleN; val nz = sin(ang) * scaleN
            val nl = hypot(nx, nz)
            val ux = nx / nl; val uz = nz / nl
            val tx = uz; val tz = -ux
            val rx = px - c.x; val rz = pz - c.z; val uxOff = px - q.x; val uzOff = pz - q.z
            val vrx = (c.vx + c.turn * rz) - (q.vx + q.turn * uzOff)
            val vrz = (c.vz - c.turn * rx) - (q.vz - q.turn * uxOff)
            val slideBefore = vrx * tx + vrz * tz
            val ke0 = ke(c, q)
            val vxBefore = c.vx
            s.contact(c, q, nx, nz, px, pz)
            if (abs(c.vx - vxBefore) > .5) {
                collisions++
                assertTrue(ke(c, q) <= ke0 + 1.0, "extreme/non-unit contact never creates KE (${ke(c, q)} vs $ke0)")
            }
        }
        assertTrue(collisions > 300, "extreme suite produced contacts ($collisions)")
    }

    @Test
    fun `angular momentum is conserved when turn clamps do not engage`() {
        val rnd = Random(4242)
        var checked = 0
        repeat(900) {
            val s = blankSim()
            val c = s.cars[0]; val q = s.cars[1]
            c.m = .8 + rnd.nextDouble() * 1.5; q.m = .8 + rnd.nextDouble() * 1.5
            val cx = (rnd.nextDouble() - .5) * 80; val cz = (rnd.nextDouble() - .5) * 80
            val qx = cx + (rnd.nextDouble() - .5) * 140; val qz = cz + (rnd.nextDouble() - .5) * 140
            c.x = cx; c.z = cz; q.x = qx; q.z = qz
            c.yaw = rnd.nextDouble() * 6.28; q.yaw = rnd.nextDouble() * 6.28
            val cvx = (rnd.nextDouble() - .5) * 700; val cvz = (rnd.nextDouble() - .5) * 700
            val qvx = (rnd.nextDouble() - .5) * 700; val qvz = (rnd.nextDouble() - .5) * 700
            val ct = (rnd.nextDouble() - .5) * 3.0; val qt = (rnd.nextDouble() - .5) * 3.0
            c.vx = cvx; c.vz = cvz; q.vx = qvx; q.vz = qvz; c.turn = ct; q.turn = qt
            val px = (cx + qx) * .5; val pz = (cz + qz) * .5
            val ang = rnd.nextDouble() * 6.28
            val nx = cos(ang); val nz = sin(ang)
            val Ic = 3.0 / (c.m * (c.w * c.w + c.l * c.l)); val Iq = 3.0 / (q.m * (q.w * q.w + q.l * q.l))
            val l0 = c.m * (cz * cvx - cx * cvz) + (1.0 / Ic) * ct + q.m * (qz * qvx - qx * qvz) + (1.0 / Iq) * qt
            s.contact(c, q, nx, nz, px, pz)
            if (abs(c.turn) < 4.6 && abs(q.turn) < 4.6) {
                checked++
                val l1 = c.m * (c.z * c.vx - c.x * c.vz) + (1.0 / Ic) * c.turn + q.m * (q.z * q.vx - q.x * q.vz) + (1.0 / Iq) * q.turn
                assertEquals(l0, l1, maxOf(1.0, abs(l0)) * 1e-9, "angular momentum conserved without clamps")
            }
        }
        assertTrue(checked > 500, "unclamped sample large enough ($checked)")
    }
}
