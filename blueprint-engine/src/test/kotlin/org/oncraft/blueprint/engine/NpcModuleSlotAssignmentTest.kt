package org.oncraft.blueprint.engine

import org.oncraft.blueprint.model.BlueprintKind
import org.oncraft.blueprint.model.EntityBlueprint
import org.oncraft.blueprint.model.HullBlueprint
import org.oncraft.blueprint.model.HullRegistry
import org.oncraft.blueprint.model.ModuleBlueprint
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.blueprint.model.ShipBlueprint
import org.oncraft.blueprint.model.WeaponSpec
import org.oncraft.entity.model.SlotDef
import org.oncraft.entity.model.SlotType
import org.oncraft.template.model.ShipTemplate
import org.oncraft.template.model.TemplateRegistry
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Модули NPC ставятся в слот по ТИПУ, а не по позиции в списке.
 *
 * Дефект, который это закрывает: `modules.getOrNull(idx)` клал `modules[i]`
 * в `providesSlots[i]`. После перехода hull_mk1 на сетку «4 оружия + 2 двигателя»
 * двигатель пирата (пятый в списке) попадал в WEAPON-слот и отбрасывался,
 * поэтому пираты стояли без двигателей и не летали.
 */
class NpcModuleSlotAssignmentTest {

    private fun modules() = ModuleRegistry().apply {
        listOf("laser_mk1", "laser_mk2", "missile_mk1").forEach { id ->
            register(
                ModuleBlueprint(
                    id = id, name = id, type = SlotType.WEAPON,
                    weaponSpec = WeaponSpec(damage = 8, range = 200),
                )
            )
        }
        register(ModuleBlueprint("shield_mk1", "shield_mk1", type = SlotType.SHIELD))
        register(ModuleBlueprint("engine_mk1", "engine_mk1", type = SlotType.ENGINE))
        register(ModuleBlueprint("scanner_mk1", "scanner_mk1", type = SlotType.SCANNER))
    }

    private fun hulls() = HullRegistry().apply {
        register(
            HullBlueprint(
                id = "hull_mk1", name = "Light",
                baseHullHp = 200, baseShieldHp = 100, baseMass = 30, maxMass = 200,
                allowOverload = true,
                providesSlots = listOf(
                    SlotDef(SlotType.WEAPON, 0, -1, 0),
                    SlotDef(SlotType.WEAPON, 1, 1, 0),
                    SlotDef(SlotType.WEAPON, 2, -1, -1),
                    SlotDef(SlotType.WEAPON, 3, 1, -1),
                    SlotDef(SlotType.ENGINE, 4, -1, 1),
                    SlotDef(SlotType.ENGINE, 5, 1, 1),
                    SlotDef(SlotType.SHIELD, 6, 0, -1),
                    SlotDef(SlotType.REACTOR, 7, 0, 0),
                    SlotDef(SlotType.SCANNER, 8, -2, 0),
                    SlotDef(SlotType.LOCATOR, 9, 2, 0),
                ),
                image = null,
            )
        )
    }

    private fun templates() = TemplateRegistry().apply {
        register(
            ShipTemplate(
                id = "pirate_ship", name = "Pirate", hullHp = 200, shieldHp = 100,
                maxFuel = 20, cargoCapacity = 200, speed = 0,
            )
        )
    }

    @Test
    fun `engine module lands in an engine slot even when listed late`() {
        // Порядок как в реальном контенте: оружие, щит, и только потом двигатель.
        val blueprint = EntityBlueprint(
            id = "pirate_raider",
            kind = BlueprintKind.SHIP,
            ship = ShipBlueprint(
                templateId = "pirate_ship",
                hullId = "hull_mk1",
                modules = listOf("laser_mk1", "missile_mk1", "shield_mk1", "engine_mk1"),
            ),
        )
        val spawner = BlueprintSpawner(templates(), modules(), hulls())

        val result = spawner.spawn(blueprint, rng = Random(7))
        val ship = result.ship
        assertNotNull(ship)

        val engineSlots = ship.slots.filter { it.type == SlotType.ENGINE && it.moduleId != null }
        assertEquals(
            1, engineSlots.size,
            "engine must be placed into an ENGINE slot; otherwise the NPC cannot fly",
        )
        assertEquals("engine_mk1", engineSlots.single().moduleId)

        val shieldSlots = ship.slots.filter { it.type == SlotType.SHIELD && it.moduleId != null }
        assertEquals(1, shieldSlots.size, "shield goes to a SHIELD slot")
        assertEquals("shield_mk1", shieldSlots.single().moduleId)

        val weaponSlots = ship.slots.filter { it.type == SlotType.WEAPON && it.moduleId != null }
        assertEquals(2, weaponSlots.size, "both weapons installed")
    }

    @Test
    fun `module without a matching slot type is dropped`() {
        val blueprint = EntityBlueprint(
            id = "no_engine_hull",
            kind = BlueprintKind.SHIP,
            ship = ShipBlueprint(
                templateId = "pirate_ship",
                hullId = "hull_mk1",
                modules = listOf("engine_mk1", "engine_mk1", "engine_mk1"),
            ),
        )
        val spawner = BlueprintSpawner(templates(), modules(), hulls())

        val ship = spawner.spawn(blueprint, rng = Random(11)).ship
        assertNotNull(ship)

        assertEquals(
            2, ship.slots.count { it.moduleId == "engine_mk1" },
            "hull has two ENGINE slots; the third engine has nowhere to go",
        )
    }

    @Test
    fun `scanner gets its own slot instead of a weapon slot`() {
        val blueprint = EntityBlueprint(
            id = "scout",
            kind = BlueprintKind.SHIP,
            ship = ShipBlueprint(
                templateId = "pirate_ship",
                hullId = "hull_mk1",
                modules = listOf("laser_mk1", "scanner_mk1"),
            ),
        )
        val spawner = BlueprintSpawner(templates(), modules(), hulls())

        val ship = spawner.spawn(blueprint, rng = Random(3)).ship
        assertNotNull(ship)

        val scanner = ship.slots.firstOrNull { it.moduleId == "scanner_mk1" }
        assertNotNull(scanner)
        assertEquals(SlotType.SCANNER, scanner.type)
    }
}
