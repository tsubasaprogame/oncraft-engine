package org.oncraft.event.engine

import org.oncraft.event.model.EventListener
import org.oncraft.event.model.GameEvent

class LoggingEventListener(
    private val writer: (String) -> Unit = { println(it) },
    private val prefix: String = "[event]"
) : EventListener {
    override fun onEvent(event: GameEvent) {
        writer("$prefix ${event::class.simpleName}: $event")
    }
}
