package org.oncraft.audio.openal

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/** Multi-producer bounded queue with guaranteed space for lifecycle commands. */
internal class BoundedCommandQueue<T>(capacity: Int) {
    private val queue = ArrayBlockingQueue<T>(capacity)

    @Synchronized
    fun offer(value: T): Boolean = queue.offer(value)

    @Synchronized
    fun offerEssential(value: T): T? {
        if (queue.offer(value)) return null
        val evicted = queue.poll()
        check(queue.offer(value)) { "Essential command could not be enqueued after eviction" }
        return evicted
    }

    fun poll(): T? = queue.poll()

    fun poll(timeout: Long, unit: TimeUnit): T? = queue.poll(timeout, unit)
}
