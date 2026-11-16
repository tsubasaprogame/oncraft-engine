package org.oncraft.space.model

import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Барицентрическая пара: планета и крупная луна качаются вокруг общего
 * центра масс. Для Плутона-Харона барицентр лежит вне Плутона.
 */
class BarycenterTest {
    private fun pair(barycenterFraction: Double): Planet {
        val charon = Moon(
            id = "charon",
            radius = 6,
            orbit = Orbit(
                centerX = 0.0,
                centerY = 0.0,
                radius = 100.0,
                periodTicks = 100,
                phase0 = 0.0,
            ),
            barycenterFraction = barycenterFraction,
        )
        return Planet(
            id = "pluto",
            radius = 4,
            orbit = Orbit(
                centerX = 1000.0,
                centerY = 1000.0,
                radius = 500.0,
                periodTicks = 1000,
                phase0 = 0.0,
            ),
            moons = listOf(charon),
        )
    }

    @Test
    fun `planet and moon share a barycenter outside the planet`() {
        val pluto = pair(barycenterFraction = 0.1)
        val charon = pluto.moons.single()

        // tick 0: барицентр на луче +X от центра орбиты.
        val (px, py) = pluto.positionAtFloat(0)
        val (cx, cy) = pluto.positionOfMoonFloat(charon, 0)
        assertClose(1490.0, px)
        assertClose(1000.0, py)
        assertClose(1590.0, cx)
        assertClose(1000.0, cy)
        // Разделение постоянно и равно радиусу орбиты луны.
        assertClose(100.0, cx - px)
        // Барицентр вне поверхности планеты.
        assertTrue(1500.0 - px > pluto.radius.toDouble(), "барицентр должен быть вне Плутона")
        // Плутон ближе к барицентру, Харон — дальше: 10 и 90 единиц.
        assertClose(1500.0, px + 10.0)
        assertClose(1500.0, cx - 90.0)
    }

    @Test
    fun `quarter period turns the pair ninety degrees`() {
        val pluto = pair(barycenterFraction = 0.1)
        val charon = pluto.moons.single()

        // Планета тоже движется по своей орбите: за 25 из 1000 тиков она
        // поворачивается на 9 градусов.
        val (px, py) = pluto.positionAtFloat(25)
        val (cx, cy) = pluto.positionOfMoonFloat(charon, 25)
        assertClose(1493.8441, px)
        assertClose(1068.2173, py)
        assertClose(1493.8441, cx)
        assertClose(1168.2173, cy)
        assertClose(100.0, cy - py)
    }

    @Test
    fun `normal moon keeps the parent on its orbit`() {
        val pluto = pair(barycenterFraction = 0.0)
        val luna = pluto.moons.single()

        assertEquals(1500, pluto.positionAt(0).x)
        assertEquals(1000, pluto.positionAt(0).y)
        val (cx, cy) = pluto.positionOfMoonFloat(luna, 0)
        assertClose(1600.0, cx)
        assertClose(1000.0, cy)
    }

    @Test
    fun `integer and float positions agree`() {
        val pluto = pair(barycenterFraction = 0.1)
        for (tick in listOf(0L, 10L, 25L, 50L, 75L, 99L)) {
            val integer = pluto.positionAt(tick)
            val (fx, fy) = pluto.positionAtFloat(tick)
            assertTrue(abs(integer.x - fx) < 1.5, "tick $tick x")
            assertTrue(abs(integer.y - fy) < 1.5, "tick $tick y")
        }
    }

    private fun assertClose(expected: Double, actual: Float) {
        assertTrue(abs(expected - actual) < 1e-3, "expected $expected, got $actual")
    }

    private fun assertClose(expected: Double, actual: Double) {
        assertTrue(abs(expected - actual) < 1e-3, "expected $expected, got $actual")
    }
}
