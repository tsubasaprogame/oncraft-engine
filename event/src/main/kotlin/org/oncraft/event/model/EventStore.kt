package org.oncraft.event.model

import org.oncraft.core.errors.Result

/**
 * Event store. For replay, logs, analytics.
 * Stub in `org.oncraft.event.engine`. Disk implementation — later.
 */
interface EventStore {
    fun append(event: GameEvent): Result<Unit>
    fun recent(limit: Int): List<GameEvent>
    fun all(): List<GameEvent>
    fun clear()
}
