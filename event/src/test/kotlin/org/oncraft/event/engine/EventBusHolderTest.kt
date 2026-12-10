package org.oncraft.event.engine

import org.oncraft.event.model.QuestStartedEvent
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class EventBusHolderTest {

    @Test
    fun `publishAndStore bus and store both receive event`() {
        val bus = InMemoryEventBus()
        val store = InMemoryEventStore(100)
        val holder = EventBusHolder(bus, store)

        var received = false
        bus.subscribe(org.oncraft.event.model.EventListener { received = true })

        val event = QuestStartedEvent("e1", 1000L, "q1", "Title")
        holder.publishAndStore(event)

        assertTrue(received)
        assertEquals(1, store.size())
        assertEquals(event, store.all()[0])
    }
}
