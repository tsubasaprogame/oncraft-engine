package org.oncraft.render.lwjgl

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RenderOriginTest {
    @Test
    fun `large absolute coordinates retain local precision`() {
        val origin = RenderOrigin.at(1_000_000_000.0, -2_000_000_000.0)
        val point = origin.relative(1_000_000_025.0, -2_000_000_040.0, 0.65f)

        assertEquals(2.5f, point.x, 0.0001f)
        assertEquals(0.65f, point.y, 0.0001f)
        assertEquals(4.0f, point.z, 0.0001f)
        val originPoint = origin.relative(origin.x, origin.y)
        assertTrue(originPoint.x == 0f)
        assertTrue(originPoint.y == 0f)
        assertTrue(originPoint.z == 0f)
    }
}
