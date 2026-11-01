package org.oncraft.render.lwjgl

import org.lwjgl.opengl.GL11C.GL_TRUE
import org.lwjgl.opengl.GL15C.GL_QUERY_RESULT
import org.lwjgl.opengl.GL15C.GL_QUERY_RESULT_AVAILABLE
import org.lwjgl.opengl.GL15C.glBeginQuery
import org.lwjgl.opengl.GL15C.glDeleteQueries
import org.lwjgl.opengl.GL15C.glEndQuery
import org.lwjgl.opengl.GL15C.glGenQueries
import org.lwjgl.opengl.GL15C.glGetQueryObjecti
import org.lwjgl.opengl.GL33C.GL_TIME_ELAPSED
import org.lwjgl.opengl.GL33C.glGetQueryObjecti64
import java.io.Closeable
import java.util.ArrayDeque

interface GpuTimerQueries {
    fun create(): Int
    fun begin(id: Int)
    fun end()
    fun available(id: Int): Boolean
    fun resultNanos(id: Int): Long
    fun delete(id: Int)
}

class LwjglGpuTimerQueries : GpuTimerQueries {
    override fun create(): Int = glGenQueries()
    override fun begin(id: Int) = glBeginQuery(GL_TIME_ELAPSED, id)
    override fun end() = glEndQuery(GL_TIME_ELAPSED)
    override fun available(id: Int): Boolean =
        glGetQueryObjecti(id, GL_QUERY_RESULT_AVAILABLE) == GL_TRUE

    override fun resultNanos(id: Int): Long = glGetQueryObjecti64(id, GL_QUERY_RESULT)
    override fun delete(id: Int) = glDeleteQueries(id)
}

class GpuFrameTimer(
    private val queries: GpuTimerQueries,
    private val capacity: Int = 8,
) : Closeable {
    private val pending = ArrayDeque<Int>()
    private var active: Int? = null
    private var closed = false

    fun beginFrame() {
        check(!closed) { "Timer is closed" }
        check(active == null) { "Previous GPU query was not ended" }
        if (pending.size >= capacity) return
        val id = queries.create()
        active = id
        queries.begin(id)
    }

    fun endFrame() {
        val id = active ?: return
        queries.end()
        pending.addLast(id)
        active = null
    }

    fun poll(): List<Long> {
        if (closed) return emptyList()
        val samples = mutableListOf<Long>()
        while (pending.isNotEmpty() && queries.available(pending.first())) {
            val id = pending.removeFirst()
            samples += queries.resultNanos(id)
            queries.delete(id)
        }
        return samples
    }

    override fun close() {
        if (closed) return
        active?.let {
            queries.end()
            queries.delete(it)
            active = null
        }
        while (pending.isNotEmpty()) queries.delete(pending.removeFirst())
        closed = true
    }
}
