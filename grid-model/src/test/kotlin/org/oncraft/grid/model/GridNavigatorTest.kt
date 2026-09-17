package org.oncraft.grid.model

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.oncraft.entity.model.Coordinates

class GridNavigatorTest {

    @Test
    fun distance_0_0_to_3_4_is_5() {
        val from = Coordinates(0, 0)
        val to = Coordinates(3, 4)
        assertEquals(5.0, GridNavigator.distance(from, to), 0.0001)
    }

    @Test
    fun distance_same_coords_is_0() {
        val from = Coordinates(10, 20)
        val to = Coordinates(10, 20)
        assertEquals(0.0, GridNavigator.distance(from, to), 0.0001)
    }

    @Test
    fun distance_0_0_to_10_0_is_10() {
        val from = Coordinates(0, 0)
        val to = Coordinates(10, 0)
        assertEquals(10.0, GridNavigator.distance(from, to), 0.0001)
    }

    @Test
    fun distance_0_0_to_0_10_is_10() {
        val from = Coordinates(0, 0)
        val to = Coordinates(0, 10)
        assertEquals(10.0, GridNavigator.distance(from, to), 0.0001)
    }

    @Test
    fun direction_0_0_to_10_0() {
        val from = Coordinates(0, 0)
        val to = Coordinates(10, 0)
        val (dx, dy) = GridNavigator.direction(from, to)
        assertEquals(1.0, dx, 0.0001)
        assertEquals(0.0, dy, 0.0001)
    }

    @Test
    fun direction_0_0_to_0_10() {
        val from = Coordinates(0, 0)
        val to = Coordinates(0, 10)
        val (dx, dy) = GridNavigator.direction(from, to)
        assertEquals(0.0, dx, 0.0001)
        assertEquals(1.0, dy, 0.0001)
    }

    @Test
    fun direction_0_0_to_minus_10_0() {
        val from = Coordinates(0, 0)
        val to = Coordinates(-10, 0)
        val (dx, dy) = GridNavigator.direction(from, to)
        assertEquals(-1.0, dx, 0.0001)
        assertEquals(0.0, dy, 0.0001)
    }

    @Test
    fun direction_same_coords_is_0_0() {
        val from = Coordinates(5, 5)
        val to = Coordinates(5, 5)
        val (dx, dy) = GridNavigator.direction(from, to)
        assertEquals(0.0, dx, 0.0001)
        assertEquals(0.0, dy, 0.0001)
    }

    @Test
    fun isWithinRadius_point_inside() {
        val center = Coordinates(0, 0)
        val point = Coordinates(3, 4)
        assertTrue(GridNavigator.isWithinRadius(center, 10, point))
    }

    @Test
    fun isWithinRadius_point_on_boundary() {
        val center = Coordinates(0, 0)
        val point = Coordinates(0, 10)
        assertTrue(GridNavigator.isWithinRadius(center, 10, point))
    }

    @Test
    fun isWithinRadius_point_outside() {
        val center = Coordinates(0, 0)
        val point = Coordinates(0, 11)
        assertFalse(GridNavigator.isWithinRadius(center, 10, point))
    }

    @Test
    fun isWithinRadius_zero_radius_same_point() {
        val center = Coordinates(5, 5)
        val point = Coordinates(5, 5)
        assertTrue(GridNavigator.isWithinRadius(center, 0, point))
    }

    @Test
    fun clamp_outside_left() {
        val coords = Coordinates(-10, 50)
        val result = GridNavigator.clamp(coords, 100, 100)
        assertEquals(0, result.x)
        assertEquals(50, result.y)
    }

    @Test
    fun clamp_outside_right() {
        val coords = Coordinates(200, 50)
        val result = GridNavigator.clamp(coords, 100, 100)
        assertEquals(99, result.x)
        assertEquals(50, result.y)
    }

    @Test
    fun clamp_outside_top() {
        val coords = Coordinates(50, -10)
        val result = GridNavigator.clamp(coords, 100, 100)
        assertEquals(50, result.x)
        assertEquals(0, result.y)
    }

    @Test
    fun clamp_outside_bottom() {
        val coords = Coordinates(50, 200)
        val result = GridNavigator.clamp(coords, 100, 100)
        assertEquals(50, result.x)
        assertEquals(99, result.y)
    }

    @Test
    fun clamp_inside_no_change() {
        val coords = Coordinates(50, 50)
        val result = GridNavigator.clamp(coords, 100, 100)
        assertEquals(50, result.x)
        assertEquals(50, result.y)
    }

    @Test
    fun clamp_on_boundary() {
        val coords = Coordinates(0, 99)
        val result = GridNavigator.clamp(coords, 100, 100)
        assertEquals(0, result.x)
        assertEquals(99, result.y)
    }
}
