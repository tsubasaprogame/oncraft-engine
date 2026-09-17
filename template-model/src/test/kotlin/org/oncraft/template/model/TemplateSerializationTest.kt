package org.oncraft.template.model

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TemplateSerializationTest {

    private val objectMapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    @Test
    fun `ItemTemplate round-trip`() {
        val original = ItemTemplate(
            id = "sword", name = "Iron Sword",
            category = "weapon", value = 100,
            stats = mapOf("damage" to 15)
        )
        val json = objectMapper.writeValueAsString(original)
        assertTrue(json.contains("\"kind\":\"item\""))
        val restored = objectMapper.readValue(json, Template::class.java) as ItemTemplate
        assertEquals(original, restored)
    }

    @Test
    fun `ShipTemplate round-trip`() {
        val original = ShipTemplate(
            id = "freighter", name = "Cargo Hauler",
            hullHp = 300, shieldHp = 100, maxFuel = 50
        )
        val json = objectMapper.writeValueAsString(original)
        assertTrue(json.contains("\"kind\":\"ship\""))
        val restored = objectMapper.readValue(json, Template::class.java) as ShipTemplate
        assertEquals(original, restored)
    }

    @Test
    fun `CharacterTemplate round-trip`() {
        val original = CharacterTemplate(
            id = "warrior", name = "Warrior",
            hp = 150, attackPower = 12, attackRange = 1
        )
        val json = objectMapper.writeValueAsString(original)
        assertTrue(json.contains("\"kind\":\"character\""))
        val restored = objectMapper.readValue(json, Template::class.java) as CharacterTemplate
        assertEquals(original, restored)
    }

    @Test
    fun `NpcTemplate round-trip`() {
        val original = NpcTemplate(
            id = "merchant", name = "Merchant",
            factionId = "traders_guild", hp = 30
        )
        val json = objectMapper.writeValueAsString(original)
        assertTrue(json.contains("\"kind\":\"npc\""))
        val restored = objectMapper.readValue(json, Template::class.java) as NpcTemplate
        assertEquals(original, restored)
    }

    @Test
    fun `sealed Template kind field in JSON`() {
        val templates = listOf(
            ItemTemplate("a", "A"),
            ShipTemplate("b", "B"),
            CharacterTemplate("c", "C"),
            NpcTemplate("d", "D")
        )
        val kinds = listOf("item", "ship", "character", "npc")
        for ((i, t) in templates.withIndex()) {
            val json = objectMapper.writeValueAsString(t)
            assertTrue(json.contains("\"kind\":\"${kinds[i]}\""), "Expected kind=$kinds[i] in $json")
        }
    }
}
