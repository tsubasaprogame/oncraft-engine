package org.oncraft.render.lwjgl

import kotlin.test.Test
import kotlin.test.assertEquals

class GpuFrameTimerTest {
    @Test
    fun `returns only completed query results in submission order`() {
        val queries = FakeQueries()
        val timer = GpuFrameTimer(queries, capacity = 2)
        timer.beginFrame()
        timer.endFrame()
        queries.results[1] = 2_000_000L
        timer.beginFrame()
        timer.endFrame()
        queries.results[2] = 3_000_000L

        assertEquals(emptyList(), timer.poll())
        queries.completed += 1
        assertEquals(listOf(2_000_000L), timer.poll())
        queries.completed += 2
        assertEquals(listOf(3_000_000L), timer.poll())
        timer.close()
    }

    @Test
    fun `close deletes active and pending queries exactly once`() {
        val queries = FakeQueries()
        val timer = GpuFrameTimer(queries)
        timer.beginFrame()
        timer.endFrame()
        timer.beginFrame()

        timer.close()
        timer.close()

        assertEquals(listOf(2, 1), queries.deleted)
    }

    private class FakeQueries : GpuTimerQueries {
        var nextId = 1
        val completed = mutableSetOf<Int>()
        val results = mutableMapOf<Int, Long>()
        val deleted = mutableListOf<Int>()
        override fun create(): Int = nextId++
        override fun begin(id: Int) = Unit
        override fun end() = Unit
        override fun available(id: Int): Boolean = id in completed
        override fun resultNanos(id: Int): Long = results.getValue(id)
        override fun delete(id: Int) { deleted += id }
    }
}
