package org.oncraft.save.model

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class SaveMetadataTest {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    @Test
    fun empty_has_default_values() {
        val m = SaveMetadata.EMPTY
        assertEquals("", m.playerName)
        assertEquals("0.5.0", m.gameVersion)
        assertEquals(0L, m.playtimeSeconds)
        assertNull(m.questTitle)
        assertNull(m.location)
        assertEquals(0L, m.fileSizeBytes)
    }

    @Test
    fun create_with_all_fields() {
        val m = SaveMetadata(
            playerName = "Ranger",
            gameVersion = "0.5.0",
            playtimeSeconds = 720L,
            questTitle = "Find the Lost Brother",
            location = "Earth",
            fileSizeBytes = 3072L
        )
        assertEquals("Ranger", m.playerName)
        assertEquals("0.5.0", m.gameVersion)
        assertEquals(720L, m.playtimeSeconds)
        assertEquals("Find the Lost Brother", m.questTitle)
        assertEquals("Earth", m.location)
        assertEquals(3072L, m.fileSizeBytes)
    }

    @Test
    fun round_trip_jackson() {
        val original = SaveMetadata(
            playerName = "Ranger",
            gameVersion = "0.5.0",
            playtimeSeconds = 720L,
            questTitle = "Find the Lost Brother",
            location = "Earth",
            fileSizeBytes = 3072L
        )
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, SaveMetadata::class.java)
        assertEquals(original, restored)
    }

    @Test
    fun default_game_version() {
        val m = SaveMetadata()
        assertEquals("0.5.0", m.gameVersion)
    }

    @Test
    fun round_trip_with_null_fields() {
        val original = SaveMetadata(
            playerName = "Test",
            gameVersion = "0.5.0",
            playtimeSeconds = 100L
        )
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, SaveMetadata::class.java)
        assertEquals("Test", restored.playerName)
        assertNull(restored.questTitle)
        assertNull(restored.location)
    }
}
