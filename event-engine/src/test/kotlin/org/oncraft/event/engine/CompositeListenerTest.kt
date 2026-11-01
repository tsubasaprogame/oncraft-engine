package org.oncraft.event.engine

import org.oncraft.event.model.EventListener
import org.oncraft.event.model.QuestStartedEvent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class CompositeListenerTest {

    @Test
    fun `three listeners all receive event`() {
        var count1 = 0
        var count2 = 0
        var count3 = 0

        val listener1 = EventListener { count1++ }
        val listener2 = EventListener { count2++ }
        val listener3 = EventListener { count3++ }

        val composite = CompositeListener(listOf(listener1, listener2, listener3))
        composite.onEvent(QuestStartedEvent("e1", 1000L, "q1", "Title"))

        assertEquals(1, count1)
        assertEquals(1, count2)
        assertEquals(1, count3)
    }
}
