package org.oncraft.event.model

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EventSerializationTest {

    private val mapper = ObjectMapper().registerModule(
        KotlinModule.Builder().build()
    )

    @Test
    fun `quest started event round-trip`() {
        val original = QuestStartedEvent(
            eventId = "e1",
            timestampMs = 1000L,
            questId = "example",
            title = "The Dark Forest"
        )
        val json = mapper.writeValueAsString(original)
        assertTrue(json.contains("\"eventType\":\"quest.started\""))
        val restored = mapper.readValue(json, GameEvent::class.java) as QuestStartedEvent
        assertEquals(original, restored)
    }

    @Test
    fun `credits changed event round-trip`() {
        val original = CreditsChangedEvent(
            eventId = "e2",
            timestampMs = 2000L,
            playerId = "p1",
            oldValue = 100L,
            newValue = 150L,
            delta = 50L
        )
        val json = mapper.writeValueAsString(original)
        assertTrue(json.contains("\"eventType\":\"player.credits_changed\""))
        val restored = mapper.readValue(json, GameEvent::class.java) as CreditsChangedEvent
        assertEquals(original, restored)
    }

    @Test
    fun `system jumped event round-trip`() {
        val original = SystemJumpedEvent(
            eventId = "e3",
            timestampMs = 3000L,
            fromSystemId = "alpha",
            toSystemId = "beta",
            fuelCost = 10,
            fuelLeft = 90
        )
        val json = mapper.writeValueAsString(original)
        assertTrue(json.contains("\"eventType\":\"galaxy.system_jumped\""))
        val restored = mapper.readValue(json, GameEvent::class.java) as SystemJumpedEvent
        assertEquals(original, restored)
    }

    @Test
    fun `game saved event round-trip`() {
        val original = GameSavedEvent(
            eventId = "e4",
            timestampMs = 4000L,
            slot = "slot1"
        )
        val json = mapper.writeValueAsString(original)
        assertTrue(json.contains("\"eventType\":\"system.game_saved\""))
        val restored = mapper.readValue(json, GameEvent::class.java) as GameSavedEvent
        assertEquals(original, restored)
    }

    @Test
    fun `quest completed event round-trip`() {
        val original = QuestCompletedEvent(
            eventId = "e5",
            timestampMs = 5000L,
            questId = "q1",
            locationCount = 5
        )
        val json = mapper.writeValueAsString(original)
        assertTrue(json.contains("\"eventType\":\"quest.completed\""))
        val restored = mapper.readValue(json, GameEvent::class.java) as QuestCompletedEvent
        assertEquals(original, restored)
    }

    @Test
    fun `quest failed event round-trip`() {
        val original = QuestFailedEvent(
            eventId = "e6",
            timestampMs = 6000L,
            questId = "q2",
            reason = "timeout"
        )
        val json = mapper.writeValueAsString(original)
        assertTrue(json.contains("\"eventType\":\"quest.failed\""))
        val restored = mapper.readValue(json, GameEvent::class.java) as QuestFailedEvent
        assertEquals(original, restored)
    }

    @Test
    fun `location entered event round-trip`() {
        val original = LocationEnteredEvent(
            eventId = "e7",
            timestampMs = 7000L,
            questId = "q1",
            locationId = "loc1",
            locationTitle = "The Cave"
        )
        val json = mapper.writeValueAsString(original)
        assertTrue(json.contains("\"eventType\":\"quest.location_entered\""))
        val restored = mapper.readValue(json, GameEvent::class.java) as LocationEnteredEvent
        assertEquals(original, restored)
    }

    @Test
    fun `transition chosen event round-trip`() {
        val original = TransitionChosenEvent(
            eventId = "e8",
            timestampMs = 8000L,
            questId = "q1",
            transitionId = "t1",
            fromLocationId = "loc1",
            toLocationId = "loc2"
        )
        val json = mapper.writeValueAsString(original)
        assertTrue(json.contains("\"eventType\":\"quest.transition_chosen\""))
        val restored = mapper.readValue(json, GameEvent::class.java) as TransitionChosenEvent
        assertEquals(original, restored)
    }

    @Test
    fun `item added event round-trip`() {
        val original = ItemAddedEvent(
            eventId = "e9",
            timestampMs = 9000L,
            playerId = "p1",
            itemId = "sword",
            count = 1,
            newTotal = 3
        )
        val json = mapper.writeValueAsString(original)
        assertTrue(json.contains("\"eventType\":\"player.item_added\""))
        val restored = mapper.readValue(json, GameEvent::class.java) as ItemAddedEvent
        assertEquals(original, restored)
    }

    @Test
    fun `item removed event round-trip`() {
        val original = ItemRemovedEvent(
            eventId = "e10",
            timestampMs = 10000L,
            playerId = "p1",
            itemId = "potion",
            count = 1,
            newTotal = 4
        )
        val json = mapper.writeValueAsString(original)
        assertTrue(json.contains("\"eventType\":\"player.item_removed\""))
        val restored = mapper.readValue(json, GameEvent::class.java) as ItemRemovedEvent
        assertEquals(original, restored)
    }

    @Test
    fun `reputation changed event round-trip`() {
        val original = ReputationChangedEvent(
            eventId = "e11",
            timestampMs = 11000L,
            actorId = "p1",
            targetId = "faction1",
            oldValue = 10,
            newValue = 15,
            delta = 5,
            reason = "quest_completed"
        )
        val json = mapper.writeValueAsString(original)
        assertTrue(json.contains("\"eventType\":\"player.reputation_changed\""))
        val restored = mapper.readValue(json, GameEvent::class.java) as ReputationChangedEvent
        assertEquals(original, restored)
    }

    @Test
    fun `planet landed event round-trip`() {
        val original = PlanetLandedEvent(
            eventId = "e12",
            timestampMs = 12000L,
            systemId = "s1",
            planetId = "p1",
            planetName = "Earth"
        )
        val json = mapper.writeValueAsString(original)
        assertTrue(json.contains("\"eventType\":\"galaxy.planet_landed\""))
        val restored = mapper.readValue(json, GameEvent::class.java) as PlanetLandedEvent
        assertEquals(original, restored)
    }

    @Test
    fun `planet took off event round-trip`() {
        val original = PlanetTookOffEvent(
            eventId = "e13",
            timestampMs = 13000L,
            planetId = "p1"
        )
        val json = mapper.writeValueAsString(original)
        assertTrue(json.contains("\"eventType\":\"galaxy.planet_took_off\""))
        val restored = mapper.readValue(json, GameEvent::class.java) as PlanetTookOffEvent
        assertEquals(original, restored)
    }

    @Test
    fun `facility entered event round-trip`() {
        val original = FacilityEnteredEvent(
            eventId = "e14",
            timestampMs = 14000L,
            planetId = "p1",
            facilityId = "f1",
            facilityType = "shop"
        )
        val json = mapper.writeValueAsString(original)
        assertTrue(json.contains("\"eventType\":\"galaxy.facility_entered\""))
        val restored = mapper.readValue(json, GameEvent::class.java) as FacilityEnteredEvent
        assertEquals(original, restored)
    }

    @Test
    fun `facility left event round-trip`() {
        val original = FacilityLeftEvent(
            eventId = "e15",
            timestampMs = 15000L,
            facilityId = "f1"
        )
        val json = mapper.writeValueAsString(original)
        assertTrue(json.contains("\"eventType\":\"galaxy.facility_left\""))
        val restored = mapper.readValue(json, GameEvent::class.java) as FacilityLeftEvent
        assertEquals(original, restored)
    }

    @Test
    fun `game loaded event round-trip`() {
        val original = GameLoadedEvent(
            eventId = "e16",
            timestampMs = 16000L,
            slot = "slot1"
        )
        val json = mapper.writeValueAsString(original)
        assertTrue(json.contains("\"eventType\":\"system.game_loaded\""))
        val restored = mapper.readValue(json, GameEvent::class.java) as GameLoadedEvent
        assertEquals(original, restored)
    }

    @Test
    fun `language changed event round-trip`() {
        val original = LanguageChangedEvent(
            eventId = "e17",
            timestampMs = 17000L,
            oldLocale = "en",
            newLocale = "ru"
        )
        val json = mapper.writeValueAsString(original)
        assertTrue(json.contains("\"eventType\":\"system.language_changed\""))
        val restored = mapper.readValue(json, GameEvent::class.java) as LanguageChangedEvent
        assertEquals(original, restored)
    }

    @Test
    fun `game mode changed event round-trip`() {
        val original = GameModeChangedEvent(
            eventId = "e18",
            timestampMs = 18000L,
            oldMode = "single",
            newMode = "turn_based"
        )
        val json = mapper.writeValueAsString(original)
        assertTrue(json.contains("\"eventType\":\"system.game_mode_changed\""))
        val restored = mapper.readValue(json, GameEvent::class.java) as GameModeChangedEvent
        assertEquals(original, restored)
    }

    @Test
    fun `module destroyed event round-trip`() {
        val original = ModuleDestroyedEvent(
            eventId = "destroyed-1",
            timestampMs = 19000L,
            shipId = "player",
            moduleId = "laser_mk1",
            slotIndex = 3,
            tick = 42L,
        )

        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, GameEvent::class.java)

        assertTrue(json.contains("\"eventType\":\"combat.module_destroyed\""))
        assertEquals(original, restored)
    }

    @Test
    fun `sealed gameevent deserialization to correct subtype`() {
        val json1 = """{"eventId":"e1","timestampMs":1000,"eventType":"quest.started","questId":"q1","title":"Test"}"""
        val event1 = mapper.readValue(json1, GameEvent::class.java)
        assertTrue(event1 is QuestStartedEvent)

        val json2 = """{"eventId":"e2","timestampMs":2000,"eventType":"player.credits_changed","playerId":"p1","oldValue":100,"newValue":200,"delta":100}"""
        val event2 = mapper.readValue(json2, GameEvent::class.java)
        assertTrue(event2 is CreditsChangedEvent)

        val json3 = """{"eventId":"e3","timestampMs":3000,"eventType":"galaxy.system_jumped","fromSystemId":"a","toSystemId":"b","fuelCost":5,"fuelLeft":95}"""
        val event3 = mapper.readValue(json3, GameEvent::class.java)
        assertTrue(event3 is SystemJumpedEvent)

        val json4 = """{"eventId":"e4","timestampMs":4000,"eventType":"system.game_saved","slot":"slot1"}"""
        val event4 = mapper.readValue(json4, GameEvent::class.java)
        assertTrue(event4 is GameSavedEvent)
    }
}
