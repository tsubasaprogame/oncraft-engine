package org.oncraft.blueprint.engine

import org.oncraft.blueprint.model.BlueprintKind
import org.oncraft.blueprint.model.EntityBlueprint
import org.oncraft.blueprint.model.HullRegistry
import org.oncraft.blueprint.model.ItemRef
import org.oncraft.blueprint.model.LootEntry
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.blueprint.model.PilotBlueprint
import org.oncraft.blueprint.model.ShipBlueprint
import org.oncraft.character.model.CharacterFactory
import org.oncraft.entity.model.Coordinates
import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotType
import org.oncraft.item.model.ItemFactory
import org.oncraft.item.model.ItemInstance
import org.oncraft.template.model.CharacterTemplate
import org.oncraft.template.model.ShipTemplate
import org.oncraft.template.model.TemplateRegistry
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BlueprintSpawnerTest {

    private val templates = TemplateRegistry().apply {
        register(ShipTemplate(
            id = "raider_ship",
            name = "Raider Ship",
            hullHp = 120,
            shieldHp = 60,
            maxFuel = 30,
            cargoCapacity = 15,
            speed = 7
        ))
        register(CharacterTemplate(
            id = "aggressive_pirate",
            name = "Aggressive Pirate",
            hp = 80,
            attackPower = 8,
            attackRange = 2,
            speed = 5
        ))
    }

    private val spawner = BlueprintSpawner(templates, ModuleRegistry(), HullRegistry())

    @Test
    fun `spawn SHIP blueprint creates ship`() {
        val blueprint = EntityBlueprint(
            id = "pirate_raider",
            kind = BlueprintKind.SHIP,
            ship = ShipBlueprint("raider_ship")
        )
        val result = spawner.spawn(blueprint, rng = Random(42))

        assertNotNull(result.ship)
        assertEquals("pirate_raider", result.blueprintId)
        assertEquals(BlueprintKind.SHIP, result.kind)
    }

    @Test
    fun `spawn SHIP without template uses fallback`() {
        val blueprint = EntityBlueprint(
            id = "unknown_ship",
            kind = BlueprintKind.SHIP,
            ship = ShipBlueprint("unknown_template")
        )
        val result = spawner.spawn(blueprint, rng = Random(42))

        assertNotNull(result.ship)
        assertEquals("unknown_template", result.ship!!.templateId)
    }

    @Test
    fun `spawn SHIP with template uses template values`() {
        val blueprint = EntityBlueprint(
            id = "pirate_raider",
            kind = BlueprintKind.SHIP,
            ship = ShipBlueprint("raider_ship")
        )
        val result = spawner.spawn(blueprint, rng = Random(42))

        assertNotNull(result.ship)
        assertEquals(120, result.ship!!.hullHp)
        assertEquals(60, result.ship!!.shieldHp)
        assertEquals(30.0, result.ship!!.maxFuel)
    }

    @Test
    fun `spawn SHIP with override stats`() {
        val blueprint = EntityBlueprint(
            id = "pirate_raider",
            kind = BlueprintKind.SHIP,
            ship = ShipBlueprint(
                templateId = "raider_ship",
                stats = mapOf("hullHp" to 80)
            )
        )
        val result = spawner.spawn(blueprint, rng = Random(42))

        assertNotNull(result.ship)
        assertEquals(80, result.ship!!.hullHp)
        assertEquals(60, result.ship!!.shieldHp) // from template
    }

    @Test
    fun `spawn NPC creates pilot without ship`() {
        val blueprint = EntityBlueprint(
            id = "barman",
            kind = BlueprintKind.NPC,
            pilot = PilotBlueprint("aggressive_pirate")
        )
        val result = spawner.spawn(blueprint, rng = Random(42))

        assertNull(result.ship)
        assertNotNull(result.pilot)
        assertEquals("barman", result.blueprintId)
    }

    @Test
    fun `spawn NPC without template uses fallback pilot`() {
        val blueprint = EntityBlueprint(
            id = "unknown_npc",
            kind = BlueprintKind.NPC,
            pilot = PilotBlueprint("unknown_npc_template")
        )
        val result = spawner.spawn(blueprint, rng = Random(42))

        assertNotNull(result.pilot)
        assertEquals("unknown_npc_template", result.pilot!!.templateId)
    }

    @Test
    fun `inventory created from ItemRef`() {
        val blueprint = EntityBlueprint(
            id = "pirate_raider",
            kind = BlueprintKind.SHIP,
            ship = ShipBlueprint("raider_ship"),
            inventory = listOf(
                ItemRef("laser_mk1", count = 2),
                ItemRef("missile_mk1", count = 5)
            )
        )
        val result = spawner.spawn(blueprint, rng = Random(42))

        assertEquals(2, result.inventory.size)
    }

    @Test
    fun `loot created via LootRoller`() {
        val blueprint = EntityBlueprint(
            id = "pirate_raider",
            kind = BlueprintKind.SHIP,
            ship = ShipBlueprint("raider_ship"),
            loot = listOf(
                LootEntry("credits", min = 50, max = 150, chance = 1.0),
                LootEntry("laser_mk1", chance = 1.0)
            )
        )
        val result = spawner.spawn(blueprint, rng = Random(42))

        assertTrue(result.loot.isNotEmpty())
        assertEquals(2, result.loot.size)
    }

    @Test
    fun `faction behavior dialogue voiceProfile passed`() {
        val blueprint = EntityBlueprint(
            id = "pirate_raider",
            kind = BlueprintKind.SHIP,
            ship = ShipBlueprint("raider_ship"),
            faction = "pirates",
            behavior = "aggressive",
            dialogue = "pirate_taunt_1",
            voiceProfile = "pirate_gruff"
        )
        val result = spawner.spawn(blueprint, rng = Random(42))

        assertEquals("pirates", result.faction)
        assertEquals("aggressive", result.behavior)
        assertEquals("pirate_taunt_1", result.dialogue)
        assertEquals("pirate_gruff", result.voiceProfile)
    }

    @Test
    fun `deterministic spawn with Random 42`() {
        val blueprint = EntityBlueprint(
            id = "pirate_raider",
            kind = BlueprintKind.SHIP,
            ship = ShipBlueprint("raider_ship"),
            loot = listOf(LootEntry("credits", min = 10, max = 100, chance = 1.0))
        )
        val r1 = spawner.spawn(blueprint, rng = Random(42))
        val r2 = spawner.spawn(blueprint, rng = Random(42))

        assertNotNull(r1.ship)
        assertNotNull(r2.ship)
        assertEquals(r1.ship!!.templateId, r2.ship!!.templateId)
        assertEquals(r1.ship!!.hullHp, r2.ship!!.hullHp)
        assertEquals(r1.loot.size, r2.loot.size)
        if (r1.loot.isNotEmpty() && r2.loot.isNotEmpty()) {
            assertEquals(r1.loot[0].count, r2.loot[0].count)
        }
    }

    @Test
    fun `slots from blueprint copied to ship instance`() {
        val blueprint = EntityBlueprint(
            id = "pirate_raider",
            kind = BlueprintKind.SHIP,
            ship = ShipBlueprint(
                templateId = "raider_ship",
                slots = listOf(
                    Slot(type = SlotType.WEAPON, index = 0),
                    Slot(type = SlotType.SHIELD, index = 1)
                )
            )
        )
        val result = spawner.spawn(blueprint, rng = Random(42))

        assertNotNull(result.ship)
        assertEquals(2, result.ship!!.slots.size)
        assertEquals(SlotType.WEAPON, result.ship!!.slots[0].type)
        assertEquals(SlotType.SHIELD, result.ship!!.slots[1].type)
    }

    @Test
    fun `empty slots in blueprint gives empty slots in ship`() {
        val blueprint = EntityBlueprint(
            id = "pirate_raider",
            kind = BlueprintKind.SHIP,
            ship = ShipBlueprint("raider_ship")
        )
        val result = spawner.spawn(blueprint, rng = Random(42))

        assertNotNull(result.ship)
        assertEquals(0, result.ship!!.slots.size)
    }
}
