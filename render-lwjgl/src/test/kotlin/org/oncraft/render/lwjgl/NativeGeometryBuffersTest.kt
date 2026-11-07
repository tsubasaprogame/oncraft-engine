package org.oncraft.render.lwjgl

import org.lwjgl.system.MemoryUtil
import kotlin.test.Test
import kotlin.test.assertEquals

class NativeGeometryBuffersTest {
    @Test
    fun `full size earth geometry is allocated outside the small lwjgl thread stack`() {
        val primitive = ModelAssetLoader.load("habitable").primitives.first()
        val vertices = NativeGeometryBuffers.floats(primitive.vertices)
        val indices = NativeGeometryBuffers.ints(primitive.indices)
        try {
            assertEquals(primitive.vertices.size, vertices.remaining())
            assertEquals(primitive.indices.size, indices.remaining())
            assertEquals(primitive.vertices.first(), vertices.get(0))
            assertEquals(primitive.indices.first(), indices.get(0))
        } finally {
            MemoryUtil.memFree(vertices)
            MemoryUtil.memFree(indices)
        }
    }

    @Test
    fun `full size cloud shell uses heap owned geometry buffers`() {
        val expected = Mesh.sphere(64, 48)
        NativeGeometryBuffers.cloudShell().use { buffers ->
            assertEquals(expected.vertices.size, buffers.vertices.remaining())
            assertEquals(expected.indices.size, buffers.indices.remaining())
        }
    }
}
