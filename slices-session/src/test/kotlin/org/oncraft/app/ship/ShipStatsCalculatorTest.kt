package org.oncraft.app.ship

import org.oncraft.blueprint.model.HullBlueprint
import org.oncraft.blueprint.model.ModuleBlueprint
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.blueprint.model.WeaponSpec
import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotDef
import org.oncraft.entity.model.SlotType
import org.oncraft.ship.model.ShipInstance
import org.oncraft.stat.model.StatModifier
import org.oncraft.stat.model.StatOp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * INVENTORY-ROADMAP шаг 1 (узкий срез): конвейер статов.
 *
 * Главное, что здесь доказывается:
 *  - порядок разрешения ADD → PERCENT → OVERRIDE даёт предсказуемый результат,
 *    то есть «одно правило сложения» вместо двух;
 *  - диминишинг стаков вынесен в одну функцию, а не в блок кода на тип модуля;
 *  - **энергия и масса считаются тем же конвейером**, а не отдельными ветками
 *    (RELEASE-SCOPE §9.5 — бой как пошаговая тактика: энергия за такт, масса на манёвр).
 */
class ShipStatsCalculatorTest {

    // --- фикстуры ---

    private fun module(
        id: String,
        type: SlotType,
        stats: Map<String, Int> = emptyMap(),
        modifiers: List<StatModifier> = emptyList(),
        mass: Int = 0,
        energyCost: Int = 0,
    ) = ModuleBlueprint(
        id = id,
        name = id,
        type = type,
        stats = stats,
        modifiers = modifiers,
        mass = mass,
        energyCost = energyCost,
        weaponSpec = if (type == SlotType.WEAPON) {
            WeaponSpec(damage = 8, range = 200)
        } else null
    )

    private fun registry(vararg modules: ModuleBlueprint) = ModuleRegistry().apply {
        modules.forEach { register(it) }
    }

    private fun slot(type: SlotType, index: Int) = Slot(type = type, index = index)

    // --- порядок разрешения ---

    @Test
    fun `ADD sums modifiers from different sources`() {
        val resolved = ShipStatsCalculator.resolve(
            listOf(
                StatModifier("engine_mk1", "speed", StatOp.ADD, 4),
                StatModifier("engine_mk2", "speed", StatOp.ADD, 6),
            ),
            base = mapOf("speed" to 5.0),
        )

        assertEquals(15.0, resolved.getValue("speed"), "5 base + 4 + 6 = 15")
    }

    @Test
    fun `PERCENT applies to the summed value, not to each source`() {
        val resolved = ShipStatsCalculator.resolve(
            listOf(
                StatModifier("a", "speed", StatOp.ADD, 5),
                StatModifier("b", "speed", StatOp.PERCENT, 10),
            ),
            base = mapOf("speed" to 10.0),
        )

        // (10 + 5) * 1.10 = 16.5, а не 10*1.1 + 5 = 16
        assertEquals(16.5, resolved.getValue("speed"), "percent must apply after all ADD")
    }

    @Test
    fun `OVERRIDE replaces the whole target regardless of order`() {
        val resolved = ShipStatsCalculator.resolve(
            listOf(
                StatModifier("a", "speed", StatOp.ADD, 50),
                StatModifier("b", "speed", StatOp.PERCENT, 200),
                StatModifier("c", "speed", StatOp.OVERRIDE, 7),
            ),
            base = mapOf("speed" to 10.0),
        )

        assertEquals(7.0, resolved.getValue("speed"), "override wins over add and percent")
    }

    @Test
    fun `negative modifier reduces value`() {
        val resolved = ShipStatsCalculator.resolve(
            listOf(StatModifier("heavy_armor", "speed", StatOp.ADD, -3)),
            base = mapOf("speed" to 10.0),
        )

        assertEquals(7.0, resolved.getValue("speed"))
    }

    // --- диминишинг ---

    @Test
    fun `diminishing halves each subsequent stack`() {
        // 15 + 10*0.5 + 5*0.25 = 15 + 5 + 1.25 = 21.25 -> 21
        assertEquals(21, ShipStatsCalculator.sumWithDiminishing(listOf(5, 15, 10)))
    }

    @Test
    fun `diminishing respects ordering regardless of input order`() {
        assertEquals(
            ShipStatsCalculator.sumWithDiminishing(listOf(5, 15, 10)),
            ShipStatsCalculator.sumWithDiminishing(listOf(15, 10, 5)),
            "largest value must always be applied without penalty",
        )
    }

    @Test
    fun `diminishing of empty list is zero`() {
        assertEquals(0, ShipStatsCalculator.sumWithDiminishing(emptyList()))
    }

    // --- масса и энергия через один конвейер ---

    @Test
    fun `energy is a per-turn combat resource summed from weapons`() {
        val reg = registry(
            module("laser_mk1", SlotType.WEAPON, energyCost = 3),
            module("laser_mk2", SlotType.WEAPON, energyCost = 5),
        )
        val stats = ShipStatsCalculator.calculate(
            slots = listOf(
                slot(SlotType.WEAPON, 0).withModule("laser_mk1"),
                slot(SlotType.WEAPON, 1).withModule("laser_mk2"),
            ),
            modules = reg,
            baseSpeed = 5, baseMaxHullHp = 100, baseMaxShieldHp = 50, baseMaxFuel = 20,
            baseMass = 30, maxMass = 100,
            allowOverload = false,
        )

        assertEquals(8, stats.energyPerTurn, "3 + 5 energy per turn from installed weapons")
    }

    @Test
    fun `mass increases with modules and affects massFactor`() {
        val reg = registry(
            module("engine_mk1", SlotType.ENGINE, stats = mapOf("speed" to 2), mass = 10),
        )
        val empty = ShipStatsCalculator.calculate(
            slots = emptyList(), modules = reg,
            baseSpeed = 5, baseMaxHullHp = 100, baseMaxShieldHp = 50, baseMaxFuel = 20,
            baseMass = 30, maxMass = 100, allowOverload = true,
        )
        val loaded = ShipStatsCalculator.calculate(
            slots = listOf(slot(SlotType.ENGINE, 0).withModule("engine_mk1")), modules = reg,
            baseSpeed = 5, baseMaxHullHp = 100, baseMaxShieldHp = 50, baseMaxFuel = 20,
            baseMass = 30, maxMass = 100, allowOverload = true,
        )

        assertEquals(30, empty.totalMass)
        assertEquals(40, loaded.totalMass, "baseMass 30 + module mass 10")
        assertTrue(
            loaded.massFactor < empty.massFactor,
            "heavier ship must manoeuvre worse: ${loaded.massFactor} < ${empty.massFactor}",
        )
        assertEquals(7, loaded.speed, "engine gives +2 speed via the same pipeline")
    }

    @Test
    fun `strict overload mode caps massFactor at empty-load value`() {
        val reg = registry(module("cargo", SlotType.CARGO, mass = 500))
        val stats = ShipStatsCalculator.calculate(
            slots = listOf(slot(SlotType.CARGO, 0).withModule("cargo")), modules = reg,
            baseSpeed = 5, baseMaxHullHp = 100, baseMaxShieldHp = 50, baseMaxFuel = 20,
            baseMass = 30, maxMass = 100, allowOverload = true,
            overloadMode = "strict",
        )

        assertTrue(stats.overloaded, "totalMass 530 > maxMass 100")
        val capped = ShipStatsCalculator.computeMassFactor(530, 30, 100, canOverload = false)
        assertEquals(capped, stats.massFactor, 0.0001f)
    }

    @Test
    fun `unknown module is skipped without crashing`() {
        val reg = registry(module("laser_mk1", SlotType.WEAPON, energyCost = 1))
        val stats = ShipStatsCalculator.calculate(
            slots = listOf(
                slot(SlotType.WEAPON, 0).withModule("laser_mk1"),
                slot(SlotType.WEAPON, 1).withModule("does_not_exist"),
            ),
            modules = reg,
            baseSpeed = 5, baseMaxHullHp = 100, baseMaxShieldHp = 50, baseMaxFuel = 20,
            baseMass = 30, maxMass = 100, allowOverload = false,
        )

        assertEquals(1, stats.energyPerTurn, "only the resolvable weapon counts")
    }

    @Test
    fun `hull slots and base hull hp flow through the calculator`() {
        val hull = HullBlueprint(
            id = "hull_mk1", name = "hull", baseHullHp = 200, baseMass = 50, maxMass = 150,
            allowOverload = false,
            providesSlots = listOf(SlotDef(SlotType.WEAPON, 0, 0, 0)),
            image = null,
        )
        val reg = registry(module("laser_mk1", SlotType.WEAPON, energyCost = 2))
        val stats = ShipStatsCalculator.calculate(
            slots = listOf(slot(SlotType.WEAPON, 0).withModule("laser_mk1")),
            modules = reg,
            baseSpeed = 5, baseMaxHullHp = hull.baseHullHp, baseMaxShieldHp = 50,
            baseMaxFuel = 20, baseMass = hull.baseMass, maxMass = hull.maxMass,
            allowOverload = hull.allowOverload,
        )

        assertEquals(200, stats.maxHullHp, "hull base hp comes from the hull")
        assertEquals(50, stats.totalMass, "hull base mass, no modules with mass")
        assertFalse(stats.overloaded)
    }

    // --- корпус как единственный источник (решение 2026-10-21) ---

    @Test
    fun `no hull means every stat is zero`() {
        val reg = registry(module("laser_mk1", SlotType.WEAPON, energyCost = 3, mass = 5))
        val stats = ShipStatsCalculator.calculate(hull = null, modules = reg)

        assertEquals(0, stats.speed)
        assertEquals(0, stats.maxHullHp)
        assertEquals(0, stats.maxShieldHp, "no hull - no shield at all")
        assertEquals(0, stats.maxFuel)
        assertEquals(0, stats.totalMass, "no hull - no mass")
        assertEquals(0, stats.maxMass)
        assertEquals(0.0f, stats.massFactor, "no hull - cannot manoeuvre")
        assertEquals(0, stats.energyPerTurn, "no hull - no slots, so no weapons")
    }

    @Test
    fun `hull provides slots shields hp and mass`() {
        val hull = HullBlueprint(
            id = "hull_mk3", name = "Heavy",
            baseHullHp = 180, baseShieldHp = 120,
            baseMass = 100, maxMass = 300, allowOverload = false,
            providesSlots = listOf(SlotDef(SlotType.WEAPON, 0, 0, 0)),
            image = null,
        )
        val reg = registry(module("laser_mk1", SlotType.WEAPON, energyCost = 4))

        // Слоты создаются из сетки корпуса, но пустые — оружие надо установить.
        val slots = listOf(slot(SlotType.WEAPON, 0).withModule("laser_mk1"))
        val stats = ShipStatsCalculator.calculate(
            slots = slots, modules = reg,
            baseSpeed = 0, baseMaxHullHp = hull.baseHullHp,
            baseMaxShieldHp = hull.baseShieldHp, baseMaxFuel = 0,
            baseMass = hull.baseMass, maxMass = hull.maxMass,
            allowOverload = hull.allowOverload,
        )

        assertEquals(180, stats.maxHullHp, "hp from hull")
        assertEquals(120, stats.maxShieldHp, "shield from hull")
        assertEquals(100, stats.totalMass, "base mass from hull")
        assertEquals(300, stats.maxMass, "max mass from hull")
        assertEquals(4, stats.energyPerTurn, "weapon installed in hull slot drains energy")
    }

    @Test
    fun `ship without hull is not flyable`() {
        val noHull = ShipInstance(
            id = "beacon", templateId = "tpl", name = "Beacon", hullId = null,
        )
        val withHull = ShipInstance(
            id = "ship", templateId = "tpl", name = "Ship", hullId = "hull_mk1",
        )

        assertFalse(noHull.hasHull, "null hullId means no hull")
        assertFalse(
            ShipInstance(id = "b2", templateId = "tpl", name = "B2", hullId = "  ").hasHull,
            "blank hullId is treated as no hull",
        )
        assertTrue(withHull.hasHull)
    }
}
