package org.oncraft.render.lwjgl

import org.lwjgl.opengl.GL33C.GL_ARRAY_BUFFER
import org.lwjgl.opengl.GL33C.GL_DYNAMIC_DRAW
import org.lwjgl.opengl.GL33C.GL_ELEMENT_ARRAY_BUFFER
import org.lwjgl.opengl.GL33C.GL_FLOAT
import org.lwjgl.opengl.GL33C.GL_STATIC_DRAW
import org.lwjgl.opengl.GL33C.GL_TRIANGLES
import org.lwjgl.opengl.GL33C.GL_UNSIGNED_INT
import org.lwjgl.opengl.GL33C.glBindBuffer
import org.lwjgl.opengl.GL33C.glBindVertexArray
import org.lwjgl.opengl.GL33C.glBufferData
import org.lwjgl.opengl.GL33C.glBufferSubData
import org.lwjgl.opengl.GL33C.glDeleteBuffers
import org.lwjgl.opengl.GL33C.glDeleteVertexArrays
import org.lwjgl.opengl.GL33C.glDrawElementsInstanced
import org.lwjgl.opengl.GL33C.glEnableVertexAttribArray
import org.lwjgl.opengl.GL33C.glGenBuffers
import org.lwjgl.opengl.GL33C.glGenVertexArrays
import org.lwjgl.opengl.GL33C.glVertexAttribDivisor
import org.lwjgl.opengl.GL33C.glVertexAttribPointer
import org.lwjgl.system.MemoryStack
import java.io.Closeable

class InstancedMesh(mesh: Mesh) : Closeable {
    private val vao = glGenVertexArrays()
    private val vbo = glGenBuffers()
    private val ebo = glGenBuffers()
    private val instanceVbo = glGenBuffers()
    private val indexCount = mesh.indices.size
    private var instanceCapacityBytes = 0
    private var packedInstances = FloatArray(0)
    private var closed = false

    init {
        glBindVertexArray(vao)
        MemoryStack.stackPush().use { stack ->
            val vertices = stack.mallocFloat(mesh.vertices.size).put(mesh.vertices).flip()
            glBindBuffer(GL_ARRAY_BUFFER, vbo)
            glBufferData(GL_ARRAY_BUFFER, vertices, GL_STATIC_DRAW)
            val indices = stack.mallocInt(mesh.indices.size).put(mesh.indices).flip()
            glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, ebo)
            glBufferData(GL_ELEMENT_ARRAY_BUFFER, indices, GL_STATIC_DRAW)
        }
        glVertexAttribPointer(0, 3, GL_FLOAT, false, 6 * Float.SIZE_BYTES, 0L)
        glEnableVertexAttribArray(0)
        glVertexAttribPointer(1, 3, GL_FLOAT, false, 6 * Float.SIZE_BYTES, 3L * Float.SIZE_BYTES)
        glEnableVertexAttribArray(1)

        glBindBuffer(GL_ARRAY_BUFFER, instanceVbo)
        for (column in 0 until 4) {
            val location = 2 + column
            glVertexAttribPointer(location, 4, GL_FLOAT, false, INSTANCE_STRIDE_BYTES, (column * 16).toLong())
            glEnableVertexAttribArray(location)
            glVertexAttribDivisor(location, 1)
        }
        for (column in 0 until 3) {
            val location = 6 + column
            glVertexAttribPointer(location, 3, GL_FLOAT, false, INSTANCE_STRIDE_BYTES, (64 + column * 12).toLong())
            glEnableVertexAttribArray(location)
            glVertexAttribDivisor(location, 1)
        }
        glVertexAttribPointer(9, 3, GL_FLOAT, false, INSTANCE_STRIDE_BYTES, 100L)
        glEnableVertexAttribArray(9)
        glVertexAttribDivisor(9, 1)
        glBindVertexArray(0)
        glBindBuffer(GL_ARRAY_BUFFER, 0)
    }

    fun draw(instances: List<MeshInstance>): RenderFrameStats {
        if (instances.isEmpty()) return RenderFrameStats()
        check(!closed) { "Mesh is closed" }
        val requiredFloats = instances.size * InstancePacker.FLOATS_PER_INSTANCE
        val requiredBytes = requiredFloats * Float.SIZE_BYTES
        glBindVertexArray(vao)
        glBindBuffer(GL_ARRAY_BUFFER, instanceVbo)
        if (requiredBytes > instanceCapacityBytes) {
            var newCapacity = instanceCapacityBytes.coerceAtLeast(INSTANCE_STRIDE_BYTES)
            while (newCapacity < requiredBytes) newCapacity *= 2
            glBufferData(GL_ARRAY_BUFFER, newCapacity.toLong(), GL_DYNAMIC_DRAW)
            instanceCapacityBytes = newCapacity
            packedInstances = FloatArray(newCapacity / Float.SIZE_BYTES)
        }
        val packed = InstancePacker.packInto(instances, packedInstances)
        glBufferSubData(GL_ARRAY_BUFFER, 0L, packed)
        glDrawElementsInstanced(GL_TRIANGLES, indexCount, GL_UNSIGNED_INT, 0L, instances.size)
        glBindVertexArray(0)
        glBindBuffer(GL_ARRAY_BUFFER, 0)
        return RenderFrameStats(
            drawnInstances = instances.size,
            drawnTriangles = indexCount / 3L * instances.size,
            drawSubmissions = 1,
        )
    }

    override fun close() {
        if (closed) return
        closed = true
        glDeleteBuffers(instanceVbo)
        glDeleteBuffers(vbo)
        glDeleteBuffers(ebo)
        glDeleteVertexArrays(vao)
    }

    private companion object {
        const val INSTANCE_STRIDE_BYTES = InstancePacker.FLOATS_PER_INSTANCE * Float.SIZE_BYTES
    }
}
