package org.oncraft.inventory.model

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.item.model.ItemFactory
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class InventorySerializationTest {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    @Test
    fun `round-trip empty inventory`() {
        val original = Inventory.EMPTY
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, Inventory::class.java)
        assertEquals(original, restored)
    }

    @Test
    fun `json does not contain computed properties`() {
        val inv = Inventory.EMPTY
        val json = mapper.writeValueAsString(inv)
        assertFalse(json.contains("\"isNotEmpty\""), "JSON must not contain 'isNotEmpty'")
        assertFalse(json.contains("\"isEmpty\""), "JSON must not contain 'isEmpty'")
        assertFalse(json.contains("\"size\""), "JSON must not contain 'size'")
    }

    @Test
    fun `round-trip with two items`() {
        val item1 = ItemFactory.create("sword", customName = "Blade", count = 1)
        val item2 = ItemFactory.create("potion", count = 5)
        val original = Inventory.EMPTY.add(item1).add(item2)
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, Inventory::class.java)
        assertEquals(original, restored)
        assertEquals(2, restored.size)
    }

    @Test
    fun `stacking is preserved after round-trip`() {
        val item1 = ItemFactory.create("potion", count = 3)
        val item2 = ItemFactory.create("potion", count = 2)
        val original = Inventory.EMPTY.add(item1).add(item2)
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, Inventory::class.java)
        assertEquals(1, restored.size)
        assertEquals(5, restored.totalCount("potion"))
    }
}
