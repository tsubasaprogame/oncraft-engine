package org.oncraft.dialogue.model

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class DialogueTriggerTest {

    private val mapper = ObjectMapper().registerModule(KotlinModule.Builder().build())

    // ---- 5 existing subtypes ----

    @Test
    fun npc_roundtrip() {
        val trigger = DialogueTrigger.Npc("npc1")
        val json = mapper.writeValueAsString(trigger)
        val restored = mapper.readValue(json, DialogueTrigger::class.java)
        assertEquals("npc1", (restored as DialogueTrigger.Npc).npcId)
    }

    @Test
    fun facility_roundtrip() {
        val trigger = DialogueTrigger.Facility("spaceport_1")
        val json = mapper.writeValueAsString(trigger)
        val restored = mapper.readValue(json, DialogueTrigger::class.java)
        assertEquals("spaceport_1", (restored as DialogueTrigger.Facility).facilityId)
    }

    @Test
    fun ship_blueprint_roundtrip() {
        val trigger = DialogueTrigger.ShipBlueprint("bp1")
        val json = mapper.writeValueAsString(trigger)
        val restored = mapper.readValue(json, DialogueTrigger::class.java)
        assertEquals("bp1", (restored as DialogueTrigger.ShipBlueprint).blueprintId)
    }

    @Test
    fun ship_instance_roundtrip() {
        val trigger = DialogueTrigger.ShipInstance("ship1")
        val json = mapper.writeValueAsString(trigger)
        val restored = mapper.readValue(json, DialogueTrigger::class.java)
        assertEquals("ship1", (restored as DialogueTrigger.ShipInstance).shipId)
    }

    @Test
    fun system_roundtrip() {
        val trigger = DialogueTrigger.System("sol")
        val json = mapper.writeValueAsString(trigger)
        val restored = mapper.readValue(json, DialogueTrigger::class.java)
        assertEquals("sol", (restored as DialogueTrigger.System).systemId)
    }

    // ---- 5 new subtypes ----

    @Test
    fun event_roundtrip() {
        val trigger = DialogueTrigger.Event("galaxy.system_jumped")
        val json = mapper.writeValueAsString(trigger)
        val restored = mapper.readValue(json, DialogueTrigger::class.java)
        assertTrue(restored is DialogueTrigger.Event)
        assertEquals("galaxy.system_jumped", (restored as DialogueTrigger.Event).eventType)
        assertEquals(0, restored.conditions.size)
    }

    @Test
    fun event_with_conditions() {
        val condition = DialogueCondition("hp > 0")
        val trigger = DialogueTrigger.Event(
            eventType = "player.item_added",
            conditions = listOf(condition)
        )
        val json = mapper.writeValueAsString(trigger)
        val restored = mapper.readValue(json, DialogueTrigger::class.java)
        assertTrue(restored is DialogueTrigger.Event)
        val eventTrigger = restored as DialogueTrigger.Event
        assertEquals("player.item_added", eventTrigger.eventType)
        assertEquals(1, eventTrigger.conditions.size)
    }

    @Test
    fun ship_in_range_roundtrip() {
        val trigger = DialogueTrigger.ShipInRange("pirate_fighter", 50.0)
        val json = mapper.writeValueAsString(trigger)
        val restored = mapper.readValue(json, DialogueTrigger::class.java)
        assertTrue(restored is DialogueTrigger.ShipInRange)
        val sir = restored as DialogueTrigger.ShipInRange
        assertEquals("pirate_fighter", sir.blueprintId)
        assertEquals(50.0, sir.rangeUnits)
    }

    @Test
    fun scanner_result_roundtrip() {
        val trigger = DialogueTrigger.ScannerResult("life_signs", "alien_nest")
        val json = mapper.writeValueAsString(trigger)
        val restored = mapper.readValue(json, DialogueTrigger::class.java)
        assertTrue(restored is DialogueTrigger.ScannerResult)
        val sr = restored as DialogueTrigger.ScannerResult
        assertEquals("life_signs", sr.targetType)
        assertEquals("alien_nest", sr.targetId)
    }

    @Test
    fun condition_roundtrip() {
        val trigger = DialogueTrigger.Condition("credits >= 1000")
        val json = mapper.writeValueAsString(trigger)
        val restored = mapper.readValue(json, DialogueTrigger::class.java)
        assertTrue(restored is DialogueTrigger.Condition)
        val cond = restored as DialogueTrigger.Condition
        assertEquals("credits >= 1000", cond.expression)
    }

    @Test
    fun manual_roundtrip() {
        val trigger = DialogueTrigger.Manual("quest_trigger_1")
        val json = mapper.writeValueAsString(trigger)
        val restored = mapper.readValue(json, DialogueTrigger::class.java)
        assertTrue(restored is DialogueTrigger.Manual)
        val manual = restored as DialogueTrigger.Manual
        assertEquals("quest_trigger_1", manual.id)
    }

    // ---- kind markers ----

    @Test
    fun kind_in_json_npc() {
        val trigger = DialogueTrigger.Npc("npc1")
        val json = mapper.writeValueAsString(trigger)
        assertEquals(true, json.contains("\"kind\":\"npc\""))
    }

    @Test
    fun kind_in_json_event() {
        val trigger = DialogueTrigger.Event("galaxy.system_jumped")
        val json = mapper.writeValueAsString(trigger)
        assertEquals(true, json.contains("\"kind\":\"event\""))
    }

    @Test
    fun kind_in_json_ship_in_range() {
        val trigger = DialogueTrigger.ShipInRange("enemy", 100.0)
        val json = mapper.writeValueAsString(trigger)
        assertEquals(true, json.contains("\"kind\":\"ship_in_range\""))
    }

    @Test
    fun kind_in_json_scanner_result() {
        val trigger = DialogueTrigger.ScannerResult("life_signs")
        val json = mapper.writeValueAsString(trigger)
        assertEquals(true, json.contains("\"kind\":\"scanner_result\""))
    }

    @Test
    fun kind_in_json_condition() {
        val trigger = DialogueTrigger.Condition("hp > 0")
        val json = mapper.writeValueAsString(trigger)
        assertEquals(true, json.contains("\"kind\":\"condition\""))
    }

    @Test
    fun kind_in_json_manual() {
        val trigger = DialogueTrigger.Manual("manual_1")
        val json = mapper.writeValueAsString(trigger)
        assertEquals(true, json.contains("\"kind\":\"manual\""))
    }
}
