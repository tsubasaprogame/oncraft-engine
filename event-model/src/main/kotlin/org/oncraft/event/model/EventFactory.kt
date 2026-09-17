package org.oncraft.event.model

import java.util.UUID

/**
 * Helper for creating events. Fills eventId and timestampMs.
 */
object EventFactory {
    fun nextId(): String = UUID.randomUUID().toString()

    fun now(): Long = System.currentTimeMillis()
}
