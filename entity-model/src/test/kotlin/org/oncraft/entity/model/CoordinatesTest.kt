package org.oncraft.entity.model

import kotlin.test.Test
import kotlin.test.assertEquals

class CoordinatesTest {

    @Test
    fun `moveAddsDxAndDy`() {
        val c = Coordinates(2, 3)
        val moved = c.move(1, 2)
        assertEquals(3, moved.x)
        assertEquals(5, moved.y)
    }

    @Test
    fun `distanceToOriginFrom34Is5`() {
        val c1 = Coordinates(3, 4)
        val c2 = Coordinates(0, 0)
        assertEquals(5.0, c1.distanceTo(c2), 0.001)
    }

    @Test
    fun `distanceToSameIsZero`() {
        val c = Coordinates(5, 10)
        assertEquals(0.0, c.distanceTo(c), 0.001)
    }
}
