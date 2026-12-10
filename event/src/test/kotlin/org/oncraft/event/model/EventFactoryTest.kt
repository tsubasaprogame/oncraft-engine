package org.oncraft.event.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EventFactoryTest {

    @Test
    fun `next id returns unique strings`() {
        val id1 = EventFactory.nextId()
        val id2 = EventFactory.nextId()
        assertTrue(id1.isNotEmpty())
        assertTrue(id2.isNotEmpty())
        assertTrue(id1 != id2)
    }

    @Test
    fun `factory event timestamp is tick times millis per tick`() {
        val tick = 123L
        val event = CreditsChangedEvent(
            eventId = EventFactory.nextId(),
            timestampMs = EventFactory.at(tick),
            playerId = "player-1",
            oldValue = 10L,
            newValue = 20L,
            delta = 10L,
        )

        assertEquals(tick * EventFactory.MILLIS_PER_TICK, event.timestampMs)
    }
}
