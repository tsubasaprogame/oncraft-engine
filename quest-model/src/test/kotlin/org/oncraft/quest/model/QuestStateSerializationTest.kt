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
    fun `deserialize Active without optional fields`() {
        val json = """
        {
          "type": "active",
          "questId": "example",
          "currentLocationId": "cave"
        }
        """.trimIndent()
        val state = mapper.readValue(json, QuestState::class.java)
        assertTrue(state is ActiveQuestState)
        assertEquals("example", state.questId)
        assertEquals("cave", state.currentLocationId)
        assertTrue(state.parameters.isEmpty())
        assertTrue(state.visitedLocationIds.isEmpty())
    }

    @Test
    fun `deserialize Completed without optional fields`() {
        val json = """
        {
          "type": "completed",
          "questId": "example",
          "currentLocationId": "victory"
        }
        """.trimIndent()
        val state = mapper.readValue(json, QuestState::class.java)
        assertTrue(state is CompletedQuestState)
        assertTrue(state.parameters.isEmpty())
        assertTrue(state.visitedLocationIds.isEmpty())
    }

    @Test
    fun `deserialize Failed without optional fields`() {
        val json = """
        {
          "type": "failed",
          "questId": "example",
          "currentLocationId": "death"
        }
        """.trimIndent()
        val state = mapper.readValue(json, QuestState::class.java)
        assertTrue(state is FailedQuestState)
        assertTrue(state.parameters.isEmpty())
        assertTrue(state.visitedLocationIds.isEmpty())
        assertTrue((state as FailedQuestState).reason.isEmpty())
    }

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
