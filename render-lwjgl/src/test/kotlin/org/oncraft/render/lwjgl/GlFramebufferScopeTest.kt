package org.oncraft.render.lwjgl

import kotlin.test.Test
import kotlin.test.assertEquals

class GlFramebufferScopeTest {
    @Test
    fun `temporary cloud target restores the previous default framebuffer`() {
        var bound = 0
        GlFramebufferScope(
            readBinding = { bound },
            bind = { bound = it },
        ).use {
            bound = 42
            assertEquals(42, bound)
        }
        assertEquals(0, bound)
    }
}
