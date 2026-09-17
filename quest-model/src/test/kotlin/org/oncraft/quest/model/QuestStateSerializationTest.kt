package org.oncraft.quest.model

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class QuestStateSerializationTest {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    @Test
    fun `Active round-trip`() {
        val original: QuestState = ActiveQuestState(
            questId = "example",
            currentLocationId = "cave",
            parameters = mapOf("hp" to 100, "ammo" to 9, "has_key" to false),
            visitedLocationIds = setOf("camp", "cave")
        )
        val json = mapper.writeValueAsString(original)
        assertTrue(json.contains("\"type\":\"active\""))
        val restored = mapper.readValue(json, QuestState::class.java)
        assertEquals(original, restored)
    }

    @Test
    fun `Completed round-trip`() {
        val original: QuestState = CompletedQuestState(
            questId = "example",
            currentLocationId = "victory",
            parameters = mapOf("hp" to 90),
            visitedLocationIds = setOf("camp", "cave", "treasure", "victory")
        )
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, QuestState::class.java)
        assertTrue(restored is CompletedQuestState)
        assertEquals(original, restored)
    }

    @Test
    fun `Failed round-trip`() {
        val original: QuestState = FailedQuestState(
            questId = "example",
            currentLocationId = "death",
            parameters = mapOf("hp" to 0),
            visitedLocationIds = setOf("camp", "cave", "death"),
            reason = "HP depleted"
        )
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, QuestState::class.java)
        assertTrue(restored is FailedQuestState)
        assertEquals("HP depleted", (restored as FailedQuestState).reason)
        assertEquals(original, restored)
    }
}
