package org.oncraft.event.engine

import org.oncraft.event.model.EventListener
import org.oncraft.event.model.ModulesWorn
import kotlin.test.Test
import kotlin.test.assertEquals

class ModulesWornRoutingTest {
    @Test
    fun `typed subscriber receives modules worn`() {
        val bus = InMemoryEventBus()
        val received = mutableListOf<ModulesWorn>()
        bus.subscribe("modules.worn", EventListener { received += it as ModulesWorn })
        val event = ModulesWorn(
            eventId = "wear-1",
            timestampMs = 33L,
            shipId = "player",
            systemId = "sys",
            slotIndexes = listOf(2),
            wearPerModule = 8,
            tick = 1L,
        )

        bus.publish(event)

        assertEquals(listOf(event), received)
    }
}
