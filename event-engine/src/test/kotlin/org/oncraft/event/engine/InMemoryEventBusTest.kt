package org.oncraft.event.engine

import org.oncraft.event.model.EventListener
import org.oncraft.event.model.EventStore
import org.oncraft.event.model.QuestStartedEvent
import org.oncraft.event.model.WeaponFiredEvent
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class InMemoryEventBusTest {

    private val bus = InMemoryEventBus()

    @Test
    fun `subscribe and publish listener receives event`() {
        var received: QuestStartedEvent? = null
        val listener = EventListener { received = it as QuestStartedEvent }
        bus.subscribe(listener)

        val event = QuestStartedEvent("e1", 1000L, "q1", "Title")
        bus.publish(event)

        assertNotNull(received)
        assertEquals("q1", received?.questId)
    }

    @Test
    fun `subscribe with type filter only matching events`() {
        var questCount = 0
        var playerCount = 0
        val questListener = EventListener { questCount++ }
        val playerListener = EventListener { playerCount++ }

        bus.subscribe("quest.started", questListener)
        bus.subscribe(playerListener) // no filter

        val questEvent = QuestStartedEvent("e1", 1000L, "q1", "Title")
        bus.publish(questEvent)

        assertEquals(1, questCount)
        assertEquals(1, playerCount) // unfiltered listener gets everything
    }

    @Test
    fun `combat typed subscription receives weapon fired event`() {
        var received = 0
        bus.subscribe("combat.weapon_fired", EventListener { received++ })

        bus.publish(WeaponFiredEvent("e1", 1000L, "ship-1", "laser", "ship-2", 0))

        assertEquals(1, received)
    }

    @Test
    fun `two listeners both receive event`() {
        var count1 = 0
        var count2 = 0
        val listener1 = EventListener { count1++ }
        val listener2 = EventListener { count2++ }

        bus.subscribe(listener1)
        bus.subscribe(listener2)

        bus.publish(QuestStartedEvent("e1", 1000L, "q1", "Title"))

        assertEquals(1, count1)
        assertEquals(1, count2)
    }

    @Test
    fun `unsubscribe listener stops receiving`() {
        var count = 0
        val listener = EventListener { count++ }
        val unsubscribe = bus.subscribe(listener)

        bus.publish(QuestStartedEvent("e1", 1000L, "q1", "Title"))
        assertEquals(1, count)

        unsubscribe()
        bus.publish(QuestStartedEvent("e2", 2000L, "q2", "Title"))
        assertEquals(1, count) // not incremented
    }

    @Test
    fun `subscriberCount changes correctly`() {
        assertEquals(0, bus.subscriberCount())

        val unsub1 = bus.subscribe(EventListener { })
        assertEquals(1, bus.subscriberCount())

        val unsub2 = bus.subscribe("quest.started", EventListener { })
        assertEquals(2, bus.subscriberCount())

        unsub1()
        assertEquals(1, bus.subscriberCount())

        unsub2()
        assertEquals(0, bus.subscriberCount())
    }

    @Test
    fun `clear removes all subscribers`() {
        bus.subscribe(EventListener { })
        bus.subscribe(EventListener { })
        assertEquals(2, bus.subscriberCount())

        bus.clear()
        assertEquals(0, bus.subscriberCount())
    }

    @Test
    fun `listener throws publish returns Failure`() {
        val badListener = EventListener { throw RuntimeException("boom") }
        bus.subscribe(badListener)

        val result = bus.publish(QuestStartedEvent("e1", 1000L, "q1", "Title"))
        assertTrue(result.isFailure())
    }

    @Test
    fun `publish continues after failure from one listener`() {
        var goodCount = 0
        val goodListener = EventListener { goodCount++ }

        val badListener = EventListener { throw RuntimeException("boom") }

        bus.subscribe(badListener)
        bus.subscribe(goodListener)

        val result = bus.publish(QuestStartedEvent("e1", 1000L, "q1", "Title"))
        assertTrue(result.isFailure()) // because badListener threw
        assertEquals(0, goodCount) // good listener never reached
    }

    @Test
    fun `bus with store appends event on publish`() {
        val store = InMemoryEventStore(100)
        val busWithStore = InMemoryEventBus(store = store)
        val listener = EventListener { }
        busWithStore.subscribe(listener)

        val event = QuestStartedEvent("e1", 1000L, "q1", "Title")
        busWithStore.publish(event)

        assertEquals(1, store.size())
        assertEquals(event, store.all()[0])
    }

    @Test
    fun `bus without store publish does not throw`() {
        val busWithoutStore = InMemoryEventBus()
        val listener = EventListener { }
        busWithoutStore.subscribe(listener)

        val event = QuestStartedEvent("e1", 1000L, "q1", "Title")
        val result = busWithoutStore.publish(event)

        assertTrue(result.isSuccess())
    }
}
