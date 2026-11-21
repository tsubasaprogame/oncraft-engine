package org.oncraft.app.slices.core

import org.oncraft.event.engine.EventBusHolder
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.event.engine.InMemoryEventStore
import org.oncraft.event.model.EventBus
import org.oncraft.tick.model.TickConfig

/**
 * TD-6c: CoreSlices — фундамент. Не знает про AppConfig.
 *
 * Правило: Core — лист. Зависит только от :core, :tick-model, :event-model.
 * Slice = data class, не singleton. Передаётся явно.
 *
 * Общего `Random` здесь нет намеренно. Один экземпляр на весь мир означает
 * гонку при многопотоке и зависимость результата от числа вызовов:
 * поменялся один потребитель — сдвинулось всё остальное.
 * ГПСЧ создаётся по месту из явного сида: `Random(seed + tick * 31 + id.hashCode())`.
 */
data class CoreSlices(
    val eventBus: EventBus,
    val eventBusHolder: EventBusHolder,
    val worldClock: WorldClock,
    val tickConfig: TickConfig,
) {
    companion object {
        /**
         * @param tickConfig конфигурация тиков (30 Hz logic).
         */
        fun load(tickConfig: TickConfig): CoreSlices {
            val eventStore = InMemoryEventStore(maxSize = 1000)
            val eventBus = InMemoryEventBus(store = eventStore)
            val eventBusHolder = EventBusHolder(eventBus, eventStore)
            return CoreSlices(
                eventBus = eventBus,
                eventBusHolder = eventBusHolder,
                worldClock = DefaultWorldClock(),
                tickConfig = tickConfig,
            )
        }
    }
}
