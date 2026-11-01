package org.oncraft.render.lwjgl

import org.joml.Vector3f
import kotlin.test.Test
import kotlin.test.assertEquals

class MeshTransformTest {
    @Test
    fun `normal matrix ignores translation and handles non uniform scale`() {
        val transform = MeshTransform.of(
            translation = Vector3f(10f, 20f, 30f),
            yawRadians = 0f,
            scale = Vector3f(2f, 1f, 1f),
        )
        val actual = transform.normal.transform(Vector3f(1f, 1f, 0f)).normalize()
        assertEquals(0.4472136f, actual.x, 0.00001f)
        assertEquals(0.8944272f, actual.y, 0.00001f)
        assertEquals(0f, actual.z, 0.00001f)
    }
}
