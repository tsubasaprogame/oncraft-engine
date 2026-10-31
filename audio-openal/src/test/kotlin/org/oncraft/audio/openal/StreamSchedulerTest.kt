package org.oncraft.audio.openal

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StreamSchedulerTest {
    @Test
    fun `two streams are pumped round robin`() {
        val scheduler = StreamScheduler<String>()
        scheduler.add(handleId = 1, generation = 10, value = "a")
        scheduler.add(handleId = 2, generation = 20, value = "b")

        assertEquals(listOf("a", "b", "a", "b"), List(4) { scheduler.nextActive()?.value })
    }

    @Test
    fun `pause and resume affect only selected stream`() {
        val scheduler = StreamScheduler<String>()
        scheduler.add(1, 10, "a")
        scheduler.add(2, 20, "b")

        scheduler.pause(1)
        assertEquals(listOf("b", "b"), List(2) { scheduler.nextActive()?.value })
        scheduler.resume(1)

        assertEquals("a", scheduler.nextActive()?.value)
        assertEquals("b", scheduler.nextActive()?.value)
    }

    @Test
    fun `remove leaves other streams independent`() {
        val scheduler = StreamScheduler<String>()
        scheduler.add(1, 10, "a")
        scheduler.add(2, 20, "b")

        assertEquals("a", scheduler.remove(1, 10))

        assertEquals(listOf("b", "b"), List(2) { scheduler.nextActive()?.value })
        assertNull(scheduler.remove(1, 10))
    }

    @Test
    fun `stale generation cannot remove or match new run`() {
        val scheduler = StreamScheduler<String>()
        scheduler.add(1, 10, "old")
        scheduler.remove(1, 10)
        scheduler.add(1, 11, "new")

        assertFalse(scheduler.isCurrent(1, 10))
        assertTrue(scheduler.isCurrent(1, 11))
        assertNull(scheduler.remove(1, 10))
        assertEquals("new", scheduler.nextActive()?.value)
    }

    @Test
    fun `empty and fully paused scheduler return null`() {
        val scheduler = StreamScheduler<String>()
        assertNull(scheduler.nextActive())
        scheduler.add(1, 10, "a")
        scheduler.pause(1)

        assertNull(scheduler.nextActive())
    }
}
