package org.oncraft.engine

/**
 * Single-threaded FIFO of deferred [EngineCommand]s.
 *
 * Insertion order is the only order. There is no priority, deduplication or
 * implicit sorting: commands that must apply in a fixed order have to be
 * enqueued in that order. Not thread-safe by design — the schedule never runs
 * systems in parallel.
 */
class CommandQueue {
    private val pending = ArrayList<EngineCommand>()

    val size: Int get() = pending.size

    val isEmpty: Boolean get() = pending.isEmpty()

    fun enqueue(command: EngineCommand) {
        pending += command
    }

    fun enqueueAll(commands: Iterable<EngineCommand>) {
        for (command in commands) {
            pending += command
        }
    }

    /** Non-destructive view of pending commands in insertion order. */
    fun snapshot(): List<EngineCommand> = pending.toList()

    /** Removes and returns all pending commands in insertion order. */
    fun drain(): List<EngineCommand> {
        if (pending.isEmpty()) return emptyList()
        val drained = pending.toList()
        pending.clear()
        return drained
    }

    fun clear() {
        pending.clear()
    }
}
