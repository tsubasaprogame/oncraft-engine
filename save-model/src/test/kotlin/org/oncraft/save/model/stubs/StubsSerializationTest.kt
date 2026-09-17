package org.oncraft.save.model.stubs

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import kotlin.test.Test
import kotlin.test.assertEquals

class StubsSerializationTest {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())

    @Test
    fun `ShipVoiceSettings round-trip`() {
        val original = ShipVoiceSettings(voiceId = "pirate", personality = "aggressive")
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, ShipVoiceSettings::class.java)
        assertEquals(original, restored)
    }

    @Test
    fun `HistoryLog round-trip`() {
        val original = HistoryLog(
            entries = listOf(
                HistoryEntry(timestamp = 1000L, type = "location_entered",
                    data = mapOf("locationId" to "cave"))
            ),
            playthroughStartedAt = 500L
        )
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, HistoryLog::class.java)
        assertEquals(original, restored)
    }

    @Test
    fun `CharacterProfile round-trip`() {
        val original = CharacterProfile(traits = listOf("brave", "sarcastic"), morality = -10)
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, CharacterProfile::class.java)
        assertEquals(original, restored)
    }

    @Test
    fun `SettingsSnapshot round-trip`() {
        val original = SettingsSnapshot(language = "ru", difficulty = "hard")
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, SettingsSnapshot::class.java)
        assertEquals(original, restored)
    }
}
