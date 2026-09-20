package org.oncraft.grid.model

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.oncraft.entity.model.Coordinates
import kotlin.test.assertFailsWith

class OrbitTest {

    @Test
    fun phase0_zero_at_tick_zero_counterclockwise() {
        val orbit = Orbit(
            centerX = 0.0, centerY = 0.0,
            radius = 100.0, periodTicks = 1000,
            phase0 = 0.0, clockwise = false
        )
        assertEquals(Coordinates(100, 0), orbit.positionAt(0))
    }

    @Test
    fun quarter_period_counterclockwise_is_top() {
        val orbit = Orbit(
            centerX = 0.0, centerY = 0.0,
            radius = 100.0, periodTicks = 1000,
            phase0 = 0.0, clockwise = false
        )
        assertEquals(Coordinates(0, 100), orbit.positionAt(250))
    }

    @Test
    fun half_period_is_left() {
        val orbit = Orbit(
            centerX = 0.0, centerY = 0.0,
            radius = 100.0, periodTicks = 1000,
            phase0 = 0.0, clockwise = false
        )
        assertEquals(Coordinates(-100, 0), orbit.positionAt(500))
    }

    @Test
    fun full_period_returns_to_start() {
        val orbit = Orbit(
            centerX = 0.0, centerY = 0.0,
            radius = 100.0, periodTicks = 1000,
            phase0 = 0.0, clockwise = false
        )
        assertEquals(orbit.positionAt(0), orbit.positionAt(1000))
    }

    @Test
    fun clockwise_reverses_direction() {
        val orbit = Orbit(
            centerX = 0.0, centerY = 0.0,
            radius = 100.0, periodTicks = 1000,
            phase0 = 0.0, clockwise = true
        )
        assertEquals(Coordinates(0, -100), orbit.positionAt(250))
    }

    @Test
    fun negative_tick_wraps_correctly() {
        val orbit = Orbit(
            centerX = 0.0, centerY = 0.0,
            radius = 100.0, periodTicks = 1000,
            phase0 = 0.0, clockwise = false
        )
        assertEquals(orbit.positionAt(750), orbit.positionAt(-250))
    }

    @Test
    fun center_offset_applied() {
        val orbit = Orbit(
            centerX = 500.0, centerY = 500.0,
            radius = 100.0, periodTicks = 1000,
            phase0 = 0.0, clockwise = false
        )
        assertEquals(Coordinates(600, 500), orbit.positionAt(0))
    }

    @Test
    fun radius_must_be_positive() {
        assertFailsWith<IllegalArgumentException> {
            Orbit(radius = 0.0, periodTicks = 100)
        }
        assertFailsWith<IllegalArgumentException> {
            Orbit(radius = -1.0, periodTicks = 100)
        }
    }

    @Test
    fun period_must_be_positive() {
        assertFailsWith<IllegalArgumentException> {
            Orbit(radius = 100.0, periodTicks = 0)
        }
        assertFailsWith<IllegalArgumentException> {
            Orbit(radius = 100.0, periodTicks = -1)
        }
    }
}
