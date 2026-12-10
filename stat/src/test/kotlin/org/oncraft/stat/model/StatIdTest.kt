package org.oncraft.stat.model

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import com.fasterxml.jackson.module.kotlin.readValue
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class StatIdTest {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())

    @Test
    fun from_json_string() {
        val id: StatId = mapper.readValue("\"stability\"")
        assertEquals(StatId("stability"), id)
        assertEquals(StatId.STABILITY, id)
    }

    @Test
    fun to_json_string() {
        val json = mapper.writeValueAsString(StatId.SPEED)
        assertEquals("\"speed\"", json)
    }

    @Test
    fun roundtrip_preserves_identity() {
        val original = StatId("custom_id")
        val json = mapper.writeValueAsString(original)
        val restored: StatId = mapper.readValue(json)
        assertEquals(original, restored)
    }

    @Test
    fun equals_compares_raw() {
        assertEquals(StatId("a"), StatId("a"))
        assertEquals(StatId.STABILITY, StatId("stability"))
    }
}
