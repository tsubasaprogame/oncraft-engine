package org.oncraft.audio.openal

import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BoundedCommandQueueTest {
    @Test
    fun `regular offer drops new command when queue is full`() {
        val queue = BoundedCommandQueue<String>(capacity = 2)

        assertTrue(queue.offer("first"))
        assertTrue(queue.offer("second"))
        assertFalse(queue.offer("dropped"))

        assertEquals("first", queue.poll(0, TimeUnit.MILLISECONDS))
        assertEquals("second", queue.poll(0, TimeUnit.MILLISECONDS))
        assertNull(queue.poll(0, TimeUnit.MILLISECONDS))
    }

    @Test
    fun `essential command evicts oldest and is always enqueued`() {
        val queue = BoundedCommandQueue<String>(capacity = 2)
        queue.offer("first")
        queue.offer("second")

        val evicted = queue.offerEssential("close")

        assertEquals("first", evicted)
        assertEquals("second", queue.poll(0, TimeUnit.MILLISECONDS))
        assertEquals("close", queue.poll(0, TimeUnit.MILLISECONDS))
    }
}
