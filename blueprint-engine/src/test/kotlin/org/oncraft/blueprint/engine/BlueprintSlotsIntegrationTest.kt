package org.oncraft.blueprint.engine

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import kotlin.random.Random
import org.oncraft.blueprint.model.BlueprintKind
import org.oncraft.blueprint.model.EntityBlueprint
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class BlueprintSlotsIntegrationTest {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    @Test
    fun `courier JSON loads with 5 slots and x y coords`() {
        val json = """{
            "id": "courier",
            "kind": "SHIP",
            "displayName": "Blackwater Courier",
            "ship": {
                "templateId": "starter_ship",
                "customName": "Swift Dart",
                "stats": {"hullHp": 70, "shieldHp": 20, "speed": 12},
                "maxSlots": 5,
                "baseMass": 40,
                "slots": [
                    {"type": "WEAPON",  "index": 0, "moduleId": "laser_mk1", "x": -1, "y": 0},
                    {"type": "WEAPON",  "index": 1, "moduleId": "laser_mk1", "x": 1,  "y": 0},
                    {"type": "SHIELD",  "index": 2, "moduleId": "shield_mk1", "x": 0,  "y": -1},
                    {"type": "ENGINE",  "index": 3, "moduleId": "engine_mk2", "x": 0,  "y": 1},
                    {"type": "LOCATOR", "index": 4, "moduleId": "locator_mk1", "x": 0,  "y": 0}
                ]
            },
            "pilot": {
                "templateId": "ranger",
                "skills": {"piloting": 9, "navigation": 7, "agility": 6}
            },
            "inventory": [
                {"templateId": "health_potion", "count": 2}
            ],
            "loot": [
                {"templateId": "credits", "min": 100, "max": 300, "chance": 1.0},
                {"templateId": "health_potion", "chance": 0.3}
            ],
            "faction": "traders",
            "reputation": {"traders": 30},
            "behavior": "trader",
            "dialogue": "barkeeper_greeting",
            "voiceProfile": "civilian_friendly"
        }"""

        val bp = mapper.readValue(json, EntityBlueprint::class.java)
        assertEquals(BlueprintKind.SHIP, bp.kind)
        assertNotNull(bp.ship)
        println("Courier slots count: ${bp.ship!!.slots.size}")
        bp.ship!!.slots.forEachIndexed { i, slot ->
            println("  Slot[$i]: type=${slot.type}, index=${slot.index}, moduleId=${slot.moduleId}, x=${slot.x}, y=${slot.y}")
        }
        assertEquals(5, bp.ship!!.slots.size, "Courier should have 5 slots")
        assertEquals(-1, bp.ship!!.slots[0].x, "WEAPON 0 x")
        assertEquals(0, bp.ship!!.slots[0].y, "WEAPON 0 y")
        assertEquals(1, bp.ship!!.slots[1].x, "WEAPON 1 x")
        assertEquals(-1, bp.ship!!.slots[2].y, "SHIELD y")
        assertEquals(1, bp.ship!!.slots[3].y, "ENGINE y")
        assertEquals("laser_mk1", bp.ship!!.slots[0].moduleId)
        assertEquals("shield_mk1", bp.ship!!.slots[2].moduleId)
        assertEquals("engine_mk2", bp.ship!!.slots[3].moduleId)
        assertEquals("locator_mk1", bp.ship!!.slots[4].moduleId)
    }

    @Test
    fun `spawn courier creates ship with 5 slots`() {
        val json = """{
            "id": "courier",
            "kind": "SHIP",
            "ship": {
                "templateId": "starter_ship",
                "customName": "Swift Dart",
                "stats": {"hullHp": 70, "shieldHp": 20, "speed": 12},
                "maxSlots": 5,
                "slots": [
                    {"type": "WEAPON",  "index": 0, "moduleId": "laser_mk1"},
                    {"type": "WEAPON",  "index": 1, "moduleId": "laser_mk1"},
                    {"type": "SHIELD",  "index": 2, "moduleId": "shield_mk1"},
                    {"type": "ENGINE",  "index": 3, "moduleId": "engine_mk2"},
                    {"type": "LOCATOR", "index": 4, "moduleId": "locator_mk1"}
                ]
            }
        }"""

        val bp = mapper.readValue(json, EntityBlueprint::class.java)
        val templates = org.oncraft.template.model.TemplateRegistry().apply {
            register(org.oncraft.template.model.ShipTemplate(
                id = "starter_ship",
                name = "Starter Ship",
                hullHp = 100,
                shieldHp = 50,
                maxFuel = 20,
                cargoCapacity = 10,
                speed = 5
            ))
        }
        val spawner = BlueprintSpawner(templates, org.oncraft.blueprint.model.ModuleRegistry(), org.oncraft.blueprint.model.HullRegistry())
        val result = spawner.spawn(bp, rng = Random(42))

        assertNotNull(result.ship)
        println("Spawned ship slots count: ${result.ship!!.slots.size}")
        result.ship!!.slots.forEachIndexed { i, slot ->
            println("  Spawned Slot[$i]: type=${slot.type}, index=${slot.index}, moduleId=${slot.moduleId}")
        }
        assertEquals(5, result.ship!!.slots.size, "Spawned ship should have 5 slots")
    }
}
