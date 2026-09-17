package org.oncraft.event.engine

import org.oncraft.core.errors.Result
import org.oncraft.event.model.EventStore
import org.oncraft.event.model.GameEvent

class InMemoryEventStore(private val maxSize: Int = 1000) : EventStore {

    init {
        require(maxSize > 0) { "maxSize must be > 0" }
    }

    private val events = ArrayDeque<GameEvent>(maxSize)

    override fun append(event: GameEvent): Result<Unit> {
        if (events.size >= maxSize) {
            events.removeFirst()
        }
        events.addLast(event)
        return Result.Success(Unit)
    }

    override fun recent(limit: Int): List<GameEvent> {
        if (limit <= 0) return emptyList()
        return events.takeLast(limit)
    }

    override fun all(): List<GameEvent> = events.toList()

    override fun clear() {
        events.clear()
    }

    fun size(): Int = events.size
    fun capacity(): Int = maxSize
}
