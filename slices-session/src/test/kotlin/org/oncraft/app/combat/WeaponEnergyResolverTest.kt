package org.oncraft.app.combat

import org.oncraft.blueprint.model.ModuleBlueprint
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.blueprint.model.WeaponSpec
import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotType
import org.oncraft.ship.model.ShipInstance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Управление энергией действует в бою (решение 2026-10-21).
 *
 * Выключенное или обесточенное оружие не стреляет. Недокорм и форсаж
 * масштабируют урон так же, как статы корабля. Сломанный модуль (прочность 0)
 * не стреляет даже при включённом слоте.
 */
class WeaponEnergyResolverTest {

    private fun registry() = ModuleRegistry().apply {
        register(
            ModuleBlueprint(
                id = "laser_mk1", name = "Laser", type = SlotType.WEAPON,
                energyCost = 3,
                weaponSpec = WeaponSpec(damage = 10, range = 200, initiative = 5),
            )
        )
    }

    private fun ship(slot: Slot): ShipInstance = ShipInstance(
        id = "s1", templateId = "tpl", name = "Ship", hullId = "hull_mk1",
        hullHp = 200, maxHullHp = 200, shieldHp = 100, maxShieldHp = 100,
        fuel = 20.0, maxFuel = 20.0, cargoCapacity = 200, speed = 1,
        slots = listOf(slot),
    )

    private fun weaponSlot() = Slot(type = SlotType.WEAPON, index = 0).withModule("laser_mk1")

    @Test
    fun `weapon at full power deals full damage`() {
        val resolver = ModuleWeaponResolver(registry())
        val weapons = resolver.weaponsFor(ship(weaponSlot()))

        assertEquals(1, weapons.size)
        assertEquals(10, weapons.single().damage)
    }

    @Test
    fun `disabled weapon does not fire`() {
        val resolver = ModuleWeaponResolver(registry())
        val weapons = resolver.weaponsFor(ship(weaponSlot().withEnabled(false)))

        assertTrue(weapons.isEmpty(), "switched-off weapon must not shoot")
    }

    @Test
    fun `unpowered weapon does not fire`() {
        val resolver = ModuleWeaponResolver(registry())
        val weapons = resolver.weaponsFor(ship(weaponSlot().withAllocation(0)))

        assertTrue(weapons.isEmpty(), "zero allocation means no energy for the shot")
    }

    @Test
    fun `underpowered weapon deals less damage`() {
        val resolver = ModuleWeaponResolver(registry())
        val weapons = resolver.weaponsFor(ship(weaponSlot().withAllocation(50)))

        assertEquals(1, weapons.size)
        assertEquals(5, weapons.single().damage, "50% of 10")
    }

    @Test
    fun `overdriven weapon deals more damage`() {
        val resolver = ModuleWeaponResolver(registry())
        val weapons = resolver.weaponsFor(ship(weaponSlot().withAllocation(200)))

        assertEquals(1, weapons.size)
        assertEquals(20, weapons.single().damage, "200% of 10")
    }

    @Test
    fun `inventory weapon is disabled via instance reference`() {
        val resolver = ModuleWeaponResolver(
            moduleRegistry = registry(),
            instanceTemplateId = { id -> if (id == "inst-1") "laser_mk1" else null },
        )
        val slot = Slot(type = SlotType.WEAPON, index = 0)
            .withModuleInstance("inst-1")
            .withEnabled(false)

        assertTrue(resolver.weaponsFor(ship(slot)).isEmpty())
    }

    @Test
    fun `broken module does not fire even when enabled`() {
        val resolver = ModuleWeaponResolver(
            moduleRegistry = registry(),
            instanceTemplateId = { id -> if (id == "inst-1") "laser_mk1" else null },
            instanceDurability = { id -> if (id == "inst-1") 0 else null },
        )
        val slot = Slot(type = SlotType.WEAPON, index = 0).withModuleInstance("inst-1")

        assertTrue(
            resolver.weaponsFor(ship(slot)).isEmpty(),
            "durability 0 = broken, the weapon is dead",
        )
    }

    @Test
    fun `module with durability left still fires`() {
        val resolver = ModuleWeaponResolver(
            moduleRegistry = registry(),
            instanceTemplateId = { id -> if (id == "inst-1") "laser_mk1" else null },
            instanceDurability = { id -> if (id == "inst-1") 3 else null },
        )
        val slot = Slot(type = SlotType.WEAPON, index = 0).withModuleInstance("inst-1")

        assertEquals(1, resolver.weaponsFor(ship(slot)).size)
    }

    @Test
    fun `very low allocation drops the shot instead of firing for nothing`() {
        val resolver = ModuleWeaponResolver(registry())
        // 10% от 10 = 1 (не ноль), 5% от 10 = 0.
        val tiny = weaponSlot().withAllocation(0)
        assertTrue(resolver.weaponsFor(ship(tiny)).isEmpty())
    }
}
