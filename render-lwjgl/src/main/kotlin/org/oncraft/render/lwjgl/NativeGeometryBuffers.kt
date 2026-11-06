package org.oncraft.render.lwjgl

import org.lwjgl.system.MemoryUtil
import java.nio.FloatBuffer
import java.nio.IntBuffer

internal class NativeMeshBuffers(
    val vertices: FloatBuffer,
    val indices: IntBuffer,
) : java.io.Closeable {
    override fun close() {
        MemoryUtil.memFree(vertices)
        MemoryUtil.memFree(indices)
    }
}

/** Heap-owned uploads: imported meshes can exceed the small LWJGL thread stack. */
internal object NativeGeometryBuffers {
    fun floats(values: FloatArray): FloatBuffer =
        MemoryUtil.memAllocFloat(values.size).put(values).flip()

    fun ints(values: IntArray): IntBuffer =
        MemoryUtil.memAllocInt(values.size).put(values).flip()

    fun cloudShell(): NativeMeshBuffers {
        val mesh = Mesh.sphere(64, 48)
        return NativeMeshBuffers(floats(mesh.vertices), ints(mesh.indices))
    }
}
