package org.oncraft.dialogue.model

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test

class DialogueActionTest {

    private val mapper = ObjectMapper().registerModule(KotlinModule.Builder().build())

    @Test
    fun give_credits_roundtrip() {
        val action = DialogueAction.GiveCredits(100L)
        val json = mapper.writeValueAsString(action)
        val restored = mapper.readValue(json, DialogueAction::class.java)
        assertEquals(100L, (restored as DialogueAction.GiveCredits).amount)
    }

    @Test
    fun start_mission_roundtrip() {
        val action = DialogueAction.StartMission("m1")
        val json = mapper.writeValueAsString(action)
        val restored = mapper.readValue(json, DialogueAction::class.java)
        assertEquals("m1", (restored as DialogueAction.StartMission).missionId)
    }

    @Test
    fun set_flag_roundtrip() {
        val action = DialogueAction.SetFlag("flag1", true)
        val json = mapper.writeValueAsString(action)
        val restored = mapper.readValue(json, DialogueAction::class.java)
        assertEquals("flag1", (restored as DialogueAction.SetFlag).flagId)
        assertEquals(true, restored.value)
    }

    @Test
    fun trigger_event_with_data() {
        val action = DialogueAction.TriggerEvent("evt1", mapOf("key" to "value"))
        val json = mapper.writeValueAsString(action)
        val restored = mapper.readValue(json, DialogueAction::class.java)
        assertEquals("evt1", (restored as DialogueAction.TriggerEvent).eventId)
        assertEquals("value", restored.data["key"])
    }

    @Test
    fun kind_in_json_give_credits() {
        val action = DialogueAction.GiveCredits(50L)
        val json = mapper.writeValueAsString(action)
        assertNotNull(json)
        assertEquals(true, json.contains("\"kind\":\"give_credits\""))
    }
}
