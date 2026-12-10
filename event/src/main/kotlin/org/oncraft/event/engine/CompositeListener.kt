package org.oncraft.event.engine

import org.oncraft.event.model.EventListener
import org.oncraft.event.model.GameEvent

class CompositeListener(private val listeners: List<EventListener>) : EventListener {
    override fun onEvent(event: GameEvent) {
        listeners.forEach { it.onEvent(event) }
    }
}
