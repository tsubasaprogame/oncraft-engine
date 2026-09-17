package org.oncraft.event.model

/**
 * Something that publishes events. Helper for services.
 * If a service has an EventBus, it can implement EventPublisher.
 */
interface EventPublisher {
    fun publish(event: GameEvent)
}
