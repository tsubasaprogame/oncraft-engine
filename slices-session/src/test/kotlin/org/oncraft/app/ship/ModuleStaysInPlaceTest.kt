package org.oncraft.app.ship

import org.oncraft.blueprint.model.HullBlueprint
import org.oncraft.blueprint.model.ModuleBlueprint
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.blueprint.model.WeaponSpec
import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotDef
import org.oncraft.entity.model.SlotType
import org.oncraft.inventory.model.Inventory
import org.oncraft.item.model.ItemInstance
import org.oncraft.ship.model.ShipInstance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Модули не переезжают по слотам сами.
 *
 * Дефект: `generateSlotsFromHull` раскладывал модули «первый свободный по типу».
 * При снятии модуля из слота 0 остальные съезжали в освободившийся слот —
 * игрок видел, что «при снятии модули перемещаются в корабле».
 *
 * Теперь модуль живёт на своём `index`, а несовпавшие возвращаются в инвентарь.
 */
class ModuleStaysInPlaceTest {

    private fun modules() = ModuleRegistry().apply {
        register(
            ModuleBlueprint(
                id = "laser_mk1", name = "Laser", type = SlotType.WEAPON,
                weaponSpec = WeaponSpec(damage = 8, range = 200),
            )
        )
        register(ModuleBlueprint("engine_mk1", "Engine", type = SlotType.ENGINE))
        register(ModuleBlueprint("shield_mk1", "Shield", type = SlotType.SHIELD))
    }

    private fun hull() = HullBlueprint(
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
        ),
        image = null,
    )

    private fun ship(slots: List<Slot>) = ShipInstance(
        id = "s1", templateId = "starter_ship", name = "Ship", hullId = "hull_mk1",
        hullHp = 200, maxHullHp = 200, shieldHp = 100, maxShieldHp = 100,
        fuel = 20.0, maxFuel = 20.0, cargoCapacity = 200, speed = 1,
        slots = slots,
    )

    @Test
    fun `removing a module does not shift the others`() {
        val hull = hull()
        val reg = modules()
        val before = ship(
            listOf(
                Slot(type = SlotType.WEAPON, index = 0, moduleId = "laser_mk1"),
                Slot(type = SlotType.WEAPON, index = 1, moduleId = "laser_mk1"),
                Slot(type = SlotType.WEAPON, index = 2),
                Slot(type = SlotType.WEAPON, index = 3),
                Slot(type = SlotType.ENGINE, index = 4, moduleId = "engine_mk1"),
                Slot(type = SlotType.ENGINE, index = 5),
                Slot(type = SlotType.SHIELD, index = 6, moduleId = "shield_mk1"),
                Slot(type = SlotType.REACTOR, index = 7),
            )
        )

        val removed = ShipLoadoutService.uninstall(
            ship = before,
            inventory = Inventory(),
            slotIndex = 0,
            nowMs = 1L,
            dock = DockingContext.InFlight,
        )
        assertNotNull(removed, "uninstall must succeed without docking")

        val after = ShipStatsRecomputer.recompute(
            ship = removed.ship,
            newSlots = removed.ship.slots,
            modules = reg,
            baseTemplate = null,
            hull = hull,
        )

        assertEquals(null, after.slots.first { it.index == 0 }.moduleId, "slot 0 cleared")
        assertEquals(
            "laser_mk1",
            after.slots.first { it.index == 1 }.moduleId,
            "slot 1 keeps its module — no shift into the freed slot",
        )
        assertEquals(
            "engine_mk1",
            after.slots.first { it.index == 4 }.moduleId,
            "engine stays on its index",
        )
        assertEquals(
            "shield_mk1",
            after.slots.first { it.index == 6 }.moduleId,
            "shield stays on its index",
        )
    }

    @Test
    fun `repeated recompute is stable`() {
        val hull = hull()
        val reg = modules()
        val base = ship(
            listOf(
                Slot(type = SlotType.WEAPON, index = 0),
                Slot(type = SlotType.WEAPON, index = 1, moduleId = "laser_mk1"),
                Slot(type = SlotType.WEAPON, index = 2),
                Slot(type = SlotType.WEAPON, index = 3),
                Slot(type = SlotType.ENGINE, index = 4, moduleId = "engine_mk1"),
                Slot(type = SlotType.ENGINE, index = 5),
                Slot(type = SlotType.SHIELD, index = 6),
                Slot(type = SlotType.REACTOR, index = 7),
            )
        )

        var current = base
        repeat(3) {
            current = ShipStatsRecomputer.recompute(current, current.slots, reg, null, hull)
        }

        assertEquals("laser_mk1", current.slots.first { it.index == 1 }.moduleId)
        assertEquals("engine_mk1", current.slots.first { it.index == 4 }.moduleId)
        assertEquals(null, current.slots.first { it.index == 0 }.moduleId)
    }

    @Test
    fun `module can be installed in flight`() {
        val inventory = Inventory().add(ItemInstance.single("inst-1", "engine_mk1"))
        val before = ship(
            (0..7).map { idx ->
                Slot(
                    type = when (idx) {
                        4, 5 -> SlotType.ENGINE
                        6 -> SlotType.SHIELD
                        7 -> SlotType.REACTOR
                        else -> SlotType.WEAPON
                    },
                    index = idx,
                )
            }
        )

        val result = ShipLoadoutService.install(
            ship = before,
            inventory = inventory,
            slotIndex = 4,
            instanceId = "inst-1",
            modules = modules(),
            dock = DockingContext.InFlight,
        )

        assertNotNull(result, "modules can be installed in open space")
        assertEquals("engine_mk1", result.ship.slots.first { it.index == 4 }.moduleId)
    }

    @Test
    fun `module can be installed with zero speed`() {
        val inventory = Inventory().add(ItemInstance.single("inst-1", "engine_mk1"))
        val before = ship(
            (0..7).map { idx ->
                Slot(
                    type = when (idx) {
                        4, 5 -> SlotType.ENGINE
                        6 -> SlotType.SHIELD
                        7 -> SlotType.REACTOR
                        else -> SlotType.WEAPON
                    },
                    index = idx,
                )
            }
        ).copy(speed = 0)

        val result = ShipLoadoutService.install(
            ship = before,
            inventory = inventory,
            slotIndex = 4,
            instanceId = "inst-1",
            modules = modules(),
            dock = DockingContext.InFlight,
        )

        assertNotNull(result, "at zero speed the player installs the engine that lets them fly")
        assertTrue(result.ship.slots.any { it.moduleId == "engine_mk1" })
    }
}
