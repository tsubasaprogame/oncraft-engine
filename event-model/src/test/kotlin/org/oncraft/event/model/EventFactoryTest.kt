package org.oncraft.event.model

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
    fun `now returns positive value`() {
        val now = EventFactory.now()
        assertTrue(now > 0)
    }
}
