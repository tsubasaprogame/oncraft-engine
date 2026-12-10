package org.oncraft.steering

import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SteeringVec2Test {

    @Test
    fun `arithmetic and geometry`() {
        val a = SteeringVec2(1.0, 2.0)
        val b = SteeringVec2(3.0, -4.0)

        assertEquals(SteeringVec2(4.0, -2.0), a + b)
        assertEquals(SteeringVec2(-2.0, 6.0), a - b)
        assertEquals(SteeringVec2(2.0, 4.0), a * 2.0)
        assertEquals(SteeringVec2(-1.0, -2.0), -a)
        assertEquals(-5.0, a.dot(b), 1e-12)
        assertEquals(-10.0, a.cross(b), 1e-12)
        assertEquals(5.0, SteeringVec2(3.0, 4.0).length(), 1e-12)
        assertEquals(25.0, SteeringVec2(3.0, 4.0).lengthSquared, 1e-12)
        assertEquals(5.0, SteeringVec2(3.0, 4.0).distanceTo(SteeringVec2.ZERO), 1e-12)
    }

    @Test
    fun `normalization and limiting`() {
        assertEquals(SteeringVec2(0.6, 0.8), SteeringVec2(3.0, 4.0).normalizedOrZero())
        assertEquals(SteeringVec2.ZERO, SteeringVec2.ZERO.normalizedOrZero())
        assertEquals(SteeringVec2(5.0, 0.0), SteeringVec2(10.0, 0.0).limited(5.0))
        assertEquals(SteeringVec2(3.0, 0.0), SteeringVec2(3.0, 0.0).limited(5.0))
        assertEquals(SteeringVec2.ZERO, SteeringVec2.ZERO.limited(5.0))
        assertTrue(SteeringVec2(1e-12, 0.0).isZero())
        assertFalse(SteeringVec2(0.1, 0.0).isZero())
    }

    @Test
    fun `fromAngle`() {
        val right = SteeringVec2.fromAngle(0.0)
        val up = SteeringVec2.fromAngle(PI / 2.0)
        assertEquals(1.0, right.x, 1e-12)
        assertEquals(0.0, right.y, 1e-12)
        assertEquals(0.0, up.x, 1e-12)
        assertEquals(1.0, up.y, 1e-12)
    }

    @Test
    fun `rejects non-finite components and parameters`() {
        assertFailsWith<IllegalArgumentException> { SteeringVec2(Double.NaN, 0.0) }
        assertFailsWith<IllegalArgumentException> { SteeringVec2(0.0, Double.POSITIVE_INFINITY) }
        assertFailsWith<IllegalArgumentException> { SteeringVec2(1.0, 0.0).limited(-1.0) }
        assertFailsWith<IllegalArgumentException> { SteeringVec2(1.0, 0.0).limited(Double.NaN) }
        assertFailsWith<IllegalArgumentException> { SteeringVec2(1.0, 0.0).scale(Double.POSITIVE_INFINITY) }
        assertFailsWith<IllegalArgumentException> { SteeringVec2(1.0, 0.0) / 0.0 }
        assertFailsWith<IllegalArgumentException> { SteeringVec2.fromAngle(Double.NaN) }
    }

    @Test
    fun `normalizes angles into half-open range`() {
        assertEquals(0.0, SteeringMath.normalizeAngle(SteeringMath.TWO_PI), 1e-12)
        assertEquals(0.0, SteeringMath.normalizeAngle(-SteeringMath.TWO_PI), 1e-12)
        val wrapped = SteeringMath.normalizeAngle(PI + 0.5)
        assertTrue(wrapped < 0.0)
        assertEquals(PI + 0.5 - SteeringMath.TWO_PI, wrapped, 1e-12)
        assertFailsWith<IllegalArgumentException> { SteeringMath.normalizeAngle(Double.NaN) }
    }

    @Test
    fun `clamp helpers validate and saturate`() {
        assertEquals(5.0, SteeringMath.clamp(10.0, 0.0, 5.0))
        assertEquals(0.0, SteeringMath.clamp(-1.0, 0.0, 5.0))
        assertEquals(0.0, SteeringMath.clampUnit(Double.NaN))
        assertEquals(1.0, SteeringMath.clampUnit(2.0))
        assertFailsWith<IllegalArgumentException> { SteeringMath.clamp(1.0, 5.0, 0.0) }
    }
}
