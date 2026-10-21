package org.oncraft.app.ship

import org.oncraft.blueprint.model.ModuleBlueprint
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.blueprint.model.WeaponSpec
import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Управление энергией модулей (решение 2026-10-21).
 *
 * Три состояния, заданные владельцем проекта:
 *  - `< 100%` — недокорм: работает слабее, износа нет;
 *  - `= 100%` — норма;
 *  - `> 100%` — форсаж: мощнее, но изнашивается быстрее;
 *  - выключен или `0%` — не работает вовсе.
 */
class ModuleEnergyAllocationTest {

    private fun engine(speed: Int = 5) = ModuleBlueprint(
        id = "engine_mk1", name = "Engine", type = SlotType.ENGINE,
        stats = mapOf("speed" to speed), energyCost = 2,
    )

    private fun laser(energyCost: Int = 3) = ModuleBlueprint(
        id = "laser_mk1", name = "Laser", type = SlotType.WEAPON,
        energyCost = energyCost, weaponSpec = WeaponSpec(damage = 10, range = 200),
    )

    private fun shield(amount: Int = 30) = ModuleBlueprint(
        id = "shield_mk1", name = "Shield", type = SlotType.SHIELD,
        stats = mapOf("maxShieldHp" to amount), energyCost = 2,
    )

    private fun reactor(capacity: Int = 50) = ModuleBlueprint(
        id = "reactor_mk1", name = "Reactor", type = SlotType.REACTOR,
        stats = mapOf("energyCapacity" to capacity),
    )

    private fun registry(vararg modules: ModuleBlueprint) = ModuleRegistry().apply {
        modules.forEach { register(it) }
    }

    private fun slot(type: SlotType, index: Int, moduleId: String?) =
        Slot(type = type, index = index).let { if (moduleId != null) it.withModule(moduleId) else it }

    private fun statsFor(vararg slots: Slot, modules: ModuleRegistry) =
        ShipStatsCalculator.calculate(
            slots = slots.toList(), modules = modules,
            baseSpeed = 0, baseMaxHullHp = 200, baseMaxShieldHp = 0,
            baseMaxFuel = 20, baseMass = 30, maxMass = 200, allowOverload = true,
        )

    // --- состояние слота ---

    @Test
    fun `new slot is enabled at normal allocation`() {
        val slot = Slot(type = SlotType.WEAPON, index = 0).withModule("laser_mk1")

        assertTrue(slot.enabled)
        assertEquals(Slot.DEFAULT_ALLOCATION, slot.energyAllocation)
        assertTrue(slot.isOperating)
        assertFalse(slot.isUnderpowered)
        assertFalse(slot.isOverdriven)
        assertEquals(1.0f, slot.efficiency)
    }

    @Test
    fun `allocation is clamped between zero and max`() {
        val slot = Slot(type = SlotType.WEAPON, index = 0).withModule("laser_mk1")

        assertEquals(0, slot.withAllocation(-50).energyAllocation)
        assertEquals(Slot.MAX_ALLOCATION, slot.withAllocation(500).energyAllocation)
        assertEquals(150, slot.withAllocation(150).energyAllocation)
    }

    @Test
    fun `disabled module does not operate`() {
        val slot = Slot(type = SlotType.WEAPON, index = 0)
            .withModule("laser_mk1")
            .withEnabled(false)

        assertFalse(slot.isOperating)
        assertFalse(slot.isOverdriven)
    }

    @Test
    fun `zero allocation means not operating`() {
        val slot = Slot(type = SlotType.WEAPON, index = 0)
            .withModule("laser_mk1")
            .withAllocation(0)

        assertTrue(slot.enabled, "module is still switched on")
        assertFalse(slot.isOperating, "but has no energy")
    }

    @Test
    fun `efficiency follows allocation`() {
        val base = Slot(type = SlotType.ENGINE, index = 0).withModule("engine_mk1")

        assertEquals(0.5f, base.withAllocation(50).efficiency)
        assertEquals(1.0f, base.withAllocation(100).efficiency)
        assertEquals(2.0f, base.withAllocation(200).efficiency)
    }

    @Test
    fun `clearing a slot resets energy settings`() {
        val slot = Slot(type = SlotType.WEAPON, index = 0)
            .withModule("laser_mk1")
            .withAllocation(180)
            .withEnabled(false)
            .cleared()

        assertTrue(slot.enabled, "fresh slot must be enabled")
        assertEquals(Slot.DEFAULT_ALLOCATION, slot.energyAllocation)
    }

    // --- влияние на статы ---

    @Test
    fun `engine at full allocation gives full speed`() {
        val reg = registry(engine(speed = 10))
        val stats = statsFor(slot(SlotType.ENGINE, 0, "engine_mk1"), modules = reg)

        assertEquals(10, stats.speed, "100% allocation = full stat")
    }

    @Test
    fun `underpowered engine is slower`() {
        val reg = registry(engine(speed = 10))
        val slot = slot(SlotType.ENGINE, 0, "engine_mk1").withAllocation(50)
        val stats = statsFor(slot, modules = reg)

        assertEquals(5, stats.speed, "50% of 10")
    }

    @Test
    fun `overdriven engine is faster`() {
        val reg = registry(engine(speed = 10))
        val slot = slot(SlotType.ENGINE, 0, "engine_mk1").withAllocation(200)
        val stats = statsFor(slot, modules = reg)

        assertEquals(20, stats.speed, "200% of 10")
    }

    @Test
    fun `disabled engine gives no speed`() {
        val reg = registry(engine(speed = 10))
        val slot = slot(SlotType.ENGINE, 0, "engine_mk1").withEnabled(false)
        val stats = statsFor(slot, modules = reg)

        assertEquals(0, stats.speed, "switched-off module is dead weight")
    }

    @Test
    fun `disabled shield gives no shield`() {
        val reg = registry(shield(amount = 30))
        val slot = slot(SlotType.SHIELD, 0, "shield_mk1").withEnabled(false)
        val stats = statsFor(slot, modules = reg)

        assertEquals(0, stats.maxShieldHp, "shield is off, so it protects nothing")
    }

    @Test
    fun `shield works when enabled`() {
        val reg = registry(shield(amount = 30))
        val stats = statsFor(slot(SlotType.SHIELD, 0, "shield_mk1"), modules = reg)

        assertEquals(30, stats.maxShieldHp)
    }

    // --- энергия ---

    @Test
    fun `disabled module does not consume energy`() {
        val reg = registry(laser(energyCost = 5), reactor(capacity = 50))
        val off = slot(SlotType.WEAPON, 0, "laser_mk1").withEnabled(false)
        val on = slot(SlotType.WEAPON, 0, "laser_mk1")
        val reactorSlot = slot(SlotType.REACTOR, 10, "reactor_mk1")

        assertEquals(0, statsFor(off, reactorSlot, modules = reg).energyPerTurn)
        assertEquals(5, statsFor(on, reactorSlot, modules = reg).energyPerTurn)
    }

    @Test
    fun `reactor itself never counts as consumption`() {
        val reg = registry(reactor(capacity = 20))
        val stats = statsFor(slot(SlotType.REACTOR, 10, "reactor_mk1"), modules = reg)

        assertEquals(20, stats.energyCapacity)
        assertEquals(0, stats.energyPerTurn, "reactor produces, never consumes")
    }

    @Test
    fun `reactor keeps working regardless of its own allocation`() {
        val reg = registry(reactor(capacity = 20))
        // Реактор с выключенным флагом — защита от «обесточил сам себя».
        val slot = slot(SlotType.REACTOR, 10, "reactor_mk1").withEnabled(false)
        val stats = statsFor(slot, modules = reg)

        assertEquals(20, stats.energyCapacity, "reactor is the source, not a consumer")
    }
}
