package org.oncraft.app.ship

import org.oncraft.blueprint.model.HullBlueprint
import org.oncraft.blueprint.model.ModuleBlueprint
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.blueprint.model.WeaponSpec
import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotDef
import org.oncraft.entity.model.SlotType
import org.oncraft.ship.model.ShipInstance
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Корпус — единственный источник HP (решение 2026-10-21).
 *
 * Дефект: HULL-слот содержит сам корпус (`moduleId = hull.id`), а в контенте
 * есть `content/modules/hull_mk*.json` с `stats.maxHullHp`. Пересчёт добавлял
 * этот бонус поверх `baseHullHp`, и корабль получал 200 (корпус) + 50 (модуль)
 * = 250 HP вместо заявленных 200.
 *
 * Щит при этом остаётся суммой: корпус даёт базу, `shield_mk*` — усиление.
 * Это осознанное разделение, а не легаси.
 */
class HullHpSingleSourceTest {

    private fun hull() = HullBlueprint(
        id = "hull_mk1", name = "Light",
        baseHullHp = 200, baseShieldHp = 100, baseMass = 30, maxMass = 200,
        allowOverload = true,
        providesSlots = listOf(
            SlotDef(SlotType.WEAPON, 0, -1, 0),
            SlotDef(SlotType.SHIELD, 6, 0, -1),
            SlotDef(SlotType.HULL, 7, 0, 0),
            SlotDef(SlotType.REACTOR, 10, 0, 1),
        ),
        image = null,
    )

    /** Ровно тот легаси-модуль, что лежит в `content/modules/hull_mk1.json`. */
    private fun modules() = ModuleRegistry().apply {
        register(
            ModuleBlueprint(
                id = "hull_mk1", name = "Hull module (legacy)", type = SlotType.HULL,
                stats = mapOf("maxHullHp" to 50),
            )
        )
        register(
            ModuleBlueprint(
                id = "shield_mk1", name = "Shield", type = SlotType.SHIELD,
                stats = mapOf("maxShieldHp" to 30),
            )
        )
        register(
            ModuleBlueprint(
                id = "laser_mk1", name = "Laser", type = SlotType.WEAPON,
                weaponSpec = WeaponSpec(damage = 5, range = 100),
            )
        )
    }

    private fun ship(vararg slots: Slot) = ShipInstance(
        id = "s1", templateId = "starter_ship", name = "Ship", hullId = "hull_mk1",
        hullHp = 200, maxHullHp = 200, shieldHp = 100, maxShieldHp = 100,
        fuel = 20.0, maxFuel = 20.0, cargoCapacity = 200, speed = 1,
        slots = slots.toList(),
    )

    private fun recompute(input: ShipInstance) = ShipStatsRecomputer.recompute(
        ship = input,
        newSlots = input.slots,
        modules = modules(),
        baseTemplate = null,
        hull = hull(),
        overloadMode = "hull",
    )

    @Test
    fun `hull module does not add hp on top of the hull`() {
        val out = recompute(
            ship(
                Slot(type = SlotType.HULL, index = 7),
                Slot(type = SlotType.REACTOR, index = 10),
            )
        )

        assertEquals(200, out.maxHullHp, "корпус 200, легаси-бонус +50 не применяется")
    }

    @Test
    fun `hull module in slot via moduleId is also ignored`() {
        // HULL-слот получает moduleId = "hull_mk1" из generateHullSlots.
        val out = recompute(
            ship(
                Slot(type = SlotType.HULL, index = 7).withModule("hull_mk1"),
                Slot(type = SlotType.REACTOR, index = 10),
            )
        )

        assertEquals(200, out.maxHullHp)
    }

    @Test
    fun `shield module still strengthens the hull base shield`() {
        val out = recompute(
            ship(
                Slot(type = SlotType.SHIELD, index = 6).withModule("shield_mk1"),
                Slot(type = SlotType.HULL, index = 7),
                Slot(type = SlotType.REACTOR, index = 10),
            )
        )

        assertEquals(130, out.maxShieldHp, "100 от корпуса + 30 от модуля щита")
    }

    @Test
    fun `no shield module means hull shield only`() {
        val out = recompute(
            ship(
                Slot(type = SlotType.HULL, index = 7),
                Slot(type = SlotType.REACTOR, index = 10),
            )
        )

        assertEquals(100, out.maxShieldHp)
    }
}
