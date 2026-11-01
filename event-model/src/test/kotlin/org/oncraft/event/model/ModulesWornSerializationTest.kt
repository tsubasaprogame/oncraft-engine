package org.oncraft.event.model

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ModulesWornSerializationTest {
    private val mapper = ObjectMapper().registerModule(KotlinModule.Builder().build())

    @Test
    fun `modules worn polymorphic round trip`() {
        val original = ModulesWorn(
            eventId = "wear-1",
            timestampMs = 66L,
            shipId = "player",
            systemId = "sys",
            slotIndexes = listOf(4),
            wearPerModule = 9,
            tick = 2L,
        )

        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, GameEvent::class.java)

        assertTrue(json.contains("\"eventType\":\"modules.worn\""))
        assertEquals(original, restored)
    }
}
