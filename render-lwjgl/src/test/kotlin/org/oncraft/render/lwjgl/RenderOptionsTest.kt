package org.oncraft.render.lwjgl

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RenderOptionsTest {
    @Test
    fun `vsync defaults to enabled and accepts an explicit false value`() {
        // Act and Assert
        assertTrue(RenderOptions.vsyncEnabled(null))
        assertTrue(RenderOptions.vsyncEnabled("true"))
        assertFalse(RenderOptions.vsyncEnabled("false"))
    }

    @Test
    fun `invalid vsync value is rejected`() {
        // Act and Assert
        assertFailsWith<IllegalArgumentException> { RenderOptions.vsyncEnabled("off") }
    }

    @Test
    fun `p95 safety limit is disabled by default and parsed from milliseconds`() {
        // Act and Assert
        assertEquals(Long.MAX_VALUE, RenderOptions.p95LimitNanos(null))
        assertEquals(33_000_000L, RenderOptions.p95LimitNanos("33"))
    }

    @Test
    fun `non-positive p95 safety limit is rejected`() {
        // Act and Assert
        assertFailsWith<IllegalArgumentException> { RenderOptions.p95LimitNanos("0") }
    }
}
