package org.oncraft.render.api

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShaderMaterialIdTest {
    @Test
    fun `accepts bounded ascii token and rejects path or empty`() {
        assertTrue(isValidShaderMaterialId("mat_a-1"))
        assertTrue(isValidShaderMaterialId("A"))
        assertTrue(isValidShaderMaterialId("a".repeat(MAX_SHADER_MATERIAL_ID_LENGTH)))
        assertFalse(isValidShaderMaterialId(""))
        assertFalse(isValidShaderMaterialId("a".repeat(MAX_SHADER_MATERIAL_ID_LENGTH + 1)))
        assertFalse(isValidShaderMaterialId("bad/id"))
        assertFalse(isValidShaderMaterialId("bad\\id"))
        assertFalse(isValidShaderMaterialId("bad.id"))
        assertFalse(isValidShaderMaterialId("bad id"))
        assertFalse(isValidShaderMaterialId("../evil"))
        assertFalse(isValidShaderMaterialId("café"))
    }
}
