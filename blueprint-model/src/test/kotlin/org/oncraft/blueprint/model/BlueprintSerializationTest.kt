package org.oncraft.blueprint.model

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class BlueprintSerializationTest {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    @Test
    fun `SHIP blueprint round-trip`() {
        val original = EntityBlueprint(
            id = "pirate_raider_basic",
            kind = BlueprintKind.SHIP,
            displayName = "Basic Pirate Raider",
            ship = ShipBlueprint(
                templateId = "raider_ship",
                customName = "Pirate Raider",
                stats = mapOf("hullHp" to 80)
            ),
            pilot = PilotBlueprint(
                templateId = "aggressive_pirate",
                skills = mapOf("gunnery" to 7)
            ),
            inventory = listOf(
                ItemRef("laser_mk1", count = 1, equipped = true),
                ItemRef("missile_mk1", count = 2)
            ),
            loot = listOf(
                LootEntry("credits", min = 50, max = 150, chance = 1.0),
                LootEntry("laser_mk1", chance = 0.3)
            ),
            faction = "pirates",
            reputation = mapOf("pirates" to 50, "traders" to -30),
            behavior = "aggressive",
            dialogue = "pirate_taunt_1",
            voiceProfile = "pirate_gruff"
        )

        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, EntityBlueprint::class.java)

        assertEquals(original, restored)
    }

    @Test
    fun `NPC blueprint round-trip without ship`() {
        val original = EntityBlueprint(
            id = "barman_starter",
            kind = BlueprintKind.NPC,
            displayName = "Barman",
            pilot = PilotBlueprint(
                templateId = "barman_template"
            ),
            faction = "traders",
            dialogue = "barman_dialogue_1"
        )

        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, EntityBlueprint::class.java)

        assertEquals(original, restored)
        assertNull(restored.ship)
    }

    @Test
    fun `STATION blueprint round-trip`() {
        val original = EntityBlueprint(
            id = "space_station_alpha",
            kind = BlueprintKind.STATION,
            displayName = "Alpha Station",
            faction = "alliance",
            dialogue = "station_dialogue_1"
        )

        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, EntityBlueprint::class.java)

        assertEquals(original, restored)
    }

    @Test
    fun `JSON contains kind SHIP`() {
        val original = EntityBlueprint(
            id = "test",
            kind = BlueprintKind.SHIP,
            ship = ShipBlueprint("ship_template")
        )
        val json = mapper.writeValueAsString(original)
        assertTrue(json.contains("\"kind\":\"SHIP\"") || json.contains("\"kind\" : \"SHIP\""))
    }

    @Test
    fun `JSON contains kind NPC`() {
        val original = EntityBlueprint(
            id = "test",
            kind = BlueprintKind.NPC,
            pilot = PilotBlueprint("npc_template")
        )
        val json = mapper.writeValueAsString(original)
        assertTrue(json.contains("\"kind\":\"NPC\"") || json.contains("\"kind\" : \"NPC\""))
    }

    @Test
    fun `JSON does not contain computed getters`() {
        val original = EntityBlueprint(
            id = "test",
            kind = BlueprintKind.SHIP,
            ship = ShipBlueprint("ship_template"),
            pilot = PilotBlueprint("npc_template"),
            inventory = listOf(ItemRef("item1")),
            loot = listOf(LootEntry("loot1"))
        )
        val json = mapper.writeValueAsString(original)
        assertFalse(json.contains("\"hasShip\""))
        assertFalse(json.contains("\"hasPilot\""))
        assertFalse(json.contains("\"hasLoot\""))
        assertFalse(json.contains("\"hasInventory\""))
    }

    @Test
    fun `LootEntry round-trip`() {
        val original = LootEntry(
            templateId = "credits",
            min = 50,
            max = 150,
            chance = 1.0
        )
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, LootEntry::class.java)
        assertEquals(original, restored)
    }

    @Test
    fun `ShipBlueprint round-trip`() {
        val original = ShipBlueprint(
            templateId = "raider_ship",
            customName = "Pirate Raider",
            stats = mapOf("hullHp" to 80)
        )
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, ShipBlueprint::class.java)
        assertEquals(original, restored)
    }

    @Test
    fun `PilotBlueprint round-trip`() {
        val original = PilotBlueprint(
            templateId = "aggressive_pirate",
            skills = mapOf("gunnery" to 7)
        )
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, PilotBlueprint::class.java)
        assertEquals(original, restored)
    }

    @Test
    fun `ItemRef round-trip`() {
        val original = ItemRef(
            templateId = "laser_mk1",
            count = 1,
            equipped = true
        )
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, ItemRef::class.java)
        assertEquals(original, restored)
    }

    @Test
    fun `ShipBlueprint with slots round-trip`() {
        val original = ShipBlueprint(
            templateId = "starter_ship",
            customName = "Swift Dart",
            stats = mapOf("hullHp" to 70, "shieldHp" to 20, "speed" to 12),
            maxSlots = 5,
            slots = listOf(
                org.oncraft.entity.model.Slot(
                    type = org.oncraft.entity.model.SlotType.WEAPON, index = 0, moduleId = "laser_mk1"
                ),
                org.oncraft.entity.model.Slot(
                    type = org.oncraft.entity.model.SlotType.WEAPON, index = 1, moduleId = "laser_mk1"
                ),
                org.oncraft.entity.model.Slot(
                    type = org.oncraft.entity.model.SlotType.SHIELD, index = 2, moduleId = "shield_mk1"
                ),
                org.oncraft.entity.model.Slot(
                    type = org.oncraft.entity.model.SlotType.ENGINE, index = 3, moduleId = "engine_mk2"
                ),
                org.oncraft.entity.model.Slot(
                    type = org.oncraft.entity.model.SlotType.LOCATOR, index = 4, moduleId = "locator_mk1"
                )
            )
        )
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, ShipBlueprint::class.java)
        assertEquals(5, restored.slots.size, "Slots count should be 5")
        assertEquals("laser_mk1", restored.slots[0].moduleId)
        assertEquals("locator_mk1", restored.slots[4].moduleId)
    }

    @Test
    fun `EntityBlueprint with ship slots from JSON`() {
        val json = """{
            "id": "test_courier",
            "kind": "SHIP",
            "ship": {
                "templateId": "starter_ship",
                "customName": "Swift Dart",
                "stats": {"hullHp": 70, "shieldHp": 20, "speed": 12},
                "maxSlots": 5,
                "slots": [
                    {"type": "WEAPON", "index": 0, "moduleId": "laser_mk1"},
                    {"type": "WEAPON", "index": 1, "moduleId": "laser_mk1"},
                    {"type": "SHIELD", "index": 2, "moduleId": "shield_mk1"},
                    {"type": "ENGINE", "index": 3, "moduleId": "engine_mk2"},
                    {"type": "LOCATOR", "index": 4, "moduleId": "locator_mk1"}
                ]
            }
        }"""
        val bp = mapper.readValue(json, EntityBlueprint::class.java)
        assertNotNull(bp.ship)
        assertEquals(5, bp.ship!!.slots.size, "Slots from JSON should be 5")
        assertEquals("laser_mk1", bp.ship!!.slots[0].moduleId)
        assertEquals("locator_mk1", bp.ship!!.slots[4].moduleId)
    }

    @Test
    fun `EntityBlueprint with defaults`() {
        val original = EntityBlueprint(
            id = "minimal",
            kind = BlueprintKind.NPC
        )
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, EntityBlueprint::class.java)
        assertEquals(original, restored)
        assertEquals("", restored.displayName)
        assertTrue(restored.inventory.isEmpty())
        assertTrue(restored.loot.isEmpty())
        assertTrue(restored.reputation.isEmpty())
    }
}
