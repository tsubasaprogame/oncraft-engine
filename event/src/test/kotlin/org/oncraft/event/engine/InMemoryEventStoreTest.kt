package org.oncraft.event.engine

import org.oncraft.event.model.QuestStartedEvent
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class InMemoryEventStoreTest {

    @Test
    fun `append and all returns events`() {
        val store = InMemoryEventStore(100)
        store.append(QuestStartedEvent("e1", 1000L, "q1", "Title"))
        store.append(QuestStartedEvent("e2", 2000L, "q2", "Title2"))

        val all = store.all()
        assertEquals(2, all.size)
        assertEquals("e1", (all[0] as QuestStartedEvent).eventId)
        assertEquals("e2", (all[1] as QuestStartedEvent).eventId)
    }

    @Test
    fun `recent returns last n events`() {
        val store = InMemoryEventStore(100)
        store.append(QuestStartedEvent("e1", 1000L, "q1", "Title"))
        store.append(QuestStartedEvent("e2", 2000L, "q2", "Title2"))
        store.append(QuestStartedEvent("e3", 3000L, "q3", "Title3"))

        val recent = store.recent(2)
        assertEquals(2, recent.size)
        assertEquals("e2", (recent[0] as QuestStartedEvent).eventId)
        assertEquals("e3", (recent[1] as QuestStartedEvent).eventId)
    }

    @Test
    fun `ring buffer maxSize=3 five events keeps last three`() {
        val store = InMemoryEventStore(3)
        store.append(QuestStartedEvent("e1", 1000L, "q1", "Title"))
        store.append(QuestStartedEvent("e2", 2000L, "q2", "Title2"))
        store.append(QuestStartedEvent("e3", 3000L, "q3", "Title3"))
        store.append(QuestStartedEvent("e4", 4000L, "q4", "Title4"))
        store.append(QuestStartedEvent("e5", 5000L, "q5", "Title5"))

        assertEquals(3, store.size())
        val all = store.all()
        assertEquals("e3", (all[0] as QuestStartedEvent).eventId)
        assertEquals("e4", (all[1] as QuestStartedEvent).eventId)
        assertEquals("e5", (all[2] as QuestStartedEvent).eventId)
    }

    @Test
    fun `recent zero returns empty`() {
        val store = InMemoryEventStore(100)
        store.append(QuestStartedEvent("e1", 1000L, "q1", "Title"))
        assertTrue(store.recent(0).isEmpty())
    }

    @Test
    fun `recent negative returns empty`() {
        val store = InMemoryEventStore(100)
        store.append(QuestStartedEvent("e1", 1000L, "q1", "Title"))
        assertTrue(store.recent(-1).isEmpty())
    }

    @Test
    fun `clear removes all events`() {
        val store = InMemoryEventStore(100)
        store.append(QuestStartedEvent("e1", 1000L, "q1", "Title"))
        store.clear()
        assertTrue(store.all().isEmpty())
        assertEquals(0, store.size())
    }

    @Test
    fun `size and capacity work correctly`() {
        val store = InMemoryEventStore(5)
        assertEquals(0, store.size())
        assertEquals(5, store.capacity())

        store.append(QuestStartedEvent("e1", 1000L, "q1", "Title"))
        assertEquals(1, store.size())
    }
}
