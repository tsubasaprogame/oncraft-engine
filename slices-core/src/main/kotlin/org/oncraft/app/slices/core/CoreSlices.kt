package org.oncraft.app.slices.core

import org.oncraft.event.engine.EventBusHolder
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.event.engine.InMemoryEventStore
import org.oncraft.event.model.EventBus
import org.oncraft.tick.model.TickConfig
import kotlin.random.Random

/**
 * TD-6c: CoreSlices — фундамент. Не знает про AppConfig.
 *
 * Правило: Core — лист. Зависит только от :core, :tick-model, :event-model.
 * Slice = data class, не singleton. Передаётся явно.
 */
data class CoreSlices(
    val eventBus: EventBus,
    val eventBusHolder: EventBusHolder,
    val worldClock: WorldClock,
    val rng: Random,
    val tickConfig: TickConfig,
) {
    companion object {
        /**
         * @param tickConfig конфигурация тиков (30 Hz logic).
         * @param rng seeded Random — детерминизм обязателен.
         */
        fun load(tickConfig: TickConfig, rng: Random): CoreSlices {
            val eventStore = InMemoryEventStore(maxSize = 1000)
            val eventBus = InMemoryEventBus(store = eventStore)
            val eventBusHolder = EventBusHolder(eventBus, eventStore)
            return CoreSlices(
                eventBus = eventBus,
                eventBusHolder = eventBusHolder,
                worldClock = DefaultWorldClock(),
                rng = rng,
                tickConfig = tickConfig,
            )
        }
    }
}
