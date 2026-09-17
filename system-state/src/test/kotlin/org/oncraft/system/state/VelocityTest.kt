package org.oncraft.system.state

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class VelocityTest {

    @Test
    fun zero_velocity_is_stationary() {
        assertTrue(Velocity.ZERO.isStationary())
    }

    @Test
    fun velocity_0_0_is_stationary() {
        val v = Velocity(0.0, 0.0)
        assertTrue(v.isStationary())
    }

    @Test
    fun velocity_1_0_is_not_stationary() {
        val v = Velocity(1.0, 0.0)
        assertFalse(v.isStationary())
    }

    @Test
    fun velocity_0_minus5_is_not_stationary() {
        val v = Velocity(0.0, -5.0)
        assertFalse(v.isStationary())
    }

    @Test
    fun magnitude_3_4_is_5_0() {
        val v = Velocity(3.0, 4.0)
        assertEquals(5.0, v.magnitude, 0.0001)
    }

    @Test
    fun magnitude_0_0_is_0_0() {
        val v = Velocity(0.0, 0.0)
        assertEquals(0.0, v.magnitude, 0.0001)
    }

    @Test
    fun magnitude_1_1_is_sqrt2() {
        val v = Velocity(1.0, 1.0)
        val expected = Math.sqrt(2.0)
        assertEquals(expected, v.magnitude, 0.0001)
    }

    @Test
    fun magnitude_negative_values() {
        val v = Velocity(-3.0, -4.0)
        assertEquals(5.0, v.magnitude, 0.0001)
    }

    @Test
    fun default_values_are_zero() {
        val v = Velocity()
        assertEquals(0.0, v.vx)
        assertEquals(0.0, v.vy)
        assertTrue(v.isStationary())
    }
}
