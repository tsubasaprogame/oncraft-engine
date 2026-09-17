package org.oncraft.event.model

/**
 * Subscriber to events. Can be filtered by event type.
 */
fun interface EventListener {
    fun onEvent(event: GameEvent)
}
