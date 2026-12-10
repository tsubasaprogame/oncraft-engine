package org.oncraft.event.engine

import org.oncraft.event.model.GameEvent

data class EventBusHolder(
    val bus: InMemoryEventBus,
    val store: InMemoryEventStore
) {
    fun publishAndStore(event: GameEvent) {
        bus.publish(event)
        store.append(event)
    }
}
