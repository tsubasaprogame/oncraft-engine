package org.oncraft.event.model

import org.oncraft.core.errors.Result

/**
 * Event bus. Only a contract. Implementation — `org.oncraft.event.engine` in this module.
 */
interface EventBus {
    /**
     * Publish an event. All subscribers receive it synchronously.
     * Returns Failure if any subscriber threw.
     */
    fun publish(event: GameEvent): Result<Unit>

    /**
     * Subscribe to all events.
     * Returns an unsubscribe function.
     */
    fun subscribe(listener: EventListener): () -> Unit

    /**
     * Subscribe to events of a specific type (by eventTypeName, "quest.started").
     * Returns an unsubscribe function.
     */
    fun subscribe(typeName: String, listener: EventListener): () -> Unit

    /**
     * Number of active subscribers.
     */
    fun subscriberCount(): Int

    /**
     * Clear all subscribers. For tests.
     */
    fun clear()
}
