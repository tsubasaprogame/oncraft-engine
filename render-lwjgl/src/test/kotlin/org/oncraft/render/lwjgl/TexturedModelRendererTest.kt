package org.oncraft.render.lwjgl

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TexturedModelRendererTest {
    @Test
    fun `blank model id uses fallback without loading an asset`() {
        assertFalse(shouldAttemptModelLoad(""))
        assertFalse(shouldAttemptModelLoad("   "))
        assertTrue(shouldAttemptModelLoad("habitable"))
    }
}
