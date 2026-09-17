package org.oncraft.item.model

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ItemSerializationTest {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    @Test
    fun `ItemInstance round-trip with customName null`() {
        val original = ItemInstance("i1", "sword", null, 1, emptyMap(), null)
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, ItemInstance::class.java)
        assertEquals(original, restored)
        assertNull(restored.customName)
    }

    @Test
    fun `JSON does not contain isStackable or stats`() {
        val original = ItemInstance("i1", "sword", null, 5, mapOf("damage" to 10), 80)
        val json = mapper.writeValueAsString(original)
        assertFalse(json.contains("\"isStackable\""), "JSON must not contain 'isStackable'")
        assertFalse(json.contains("\"stats\""), "JSON must not contain 'stats'")
    }

    @Test
    fun `ItemInstance round-trip with customName`() {
        val original = ItemInstance("i1", "sword", "Клинок Судьбы", 1, mapOf("damage" to 10), 100)
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, ItemInstance::class.java)
        assertEquals(original, restored)
        assertEquals("Клинок Судьбы", restored.customName)
    }

    @Test
    fun `JSON does not contain name field`() {
        val original = ItemInstance("i1", "sword", "Клинок", 1, mapOf("damage" to 5), 80)
        val json = mapper.writeValueAsString(original)
        assertFalse(json.contains("\"name\""), "JSON must not contain 'name' field (only 'customName')")
        assertTrue(json.contains("\"customName\""), "JSON must contain 'customName' field")
    }

    @Test
    fun `ItemInstance round-trip with stack`() {
        val original = ItemInstance("i1", "gold", null, 50, emptyMap(), null)
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, ItemInstance::class.java)
        assertEquals(original, restored)
    }

    @Test
    fun `ItemInstance round-trip with empty customStats`() {
        val original = ItemInstance("i1", "potion", null, 1, emptyMap(), null)
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, ItemInstance::class.java)
        assertEquals(original, restored)
    }
}
