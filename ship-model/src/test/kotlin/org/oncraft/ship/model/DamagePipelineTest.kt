package org.oncraft.ship.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Конвейер урона в стиле WC3 (решение владельца 2026-10-24).
 *
 * Щит — процентная редукция от вложенной энергии, броня корпуса — плоское
 * число, затем прочие модули, затем hullHp. Порядок фиксирован: процент до
 * вычитания и после дают разные числа.
 */
class DamagePipelineTest {

    @Test
    fun `owner example - 100 damage, 10 percent shield, 2 armor gives 88`() {
        val r = DamagePipeline.apply(
            incoming = 100,
            shieldReductionPercent = 10,
            hullArmor = 2,
        )

        assertEquals(90, r.afterShield, "щит отбил 10%")
        assertEquals(88, r.afterArmor, "броня корпуса отняла 2")
        assertEquals(88, r.hullDamage, "столько дошло до корпуса")
        assertEquals(10, r.shieldAbsorbed, "для попапа урона щитом")
    }

    @Test
    fun `no shield no armor - full damage`() {
        val r = DamagePipeline.apply(100, shieldReductionPercent = 0, hullArmor = 0)
        assertEquals(100, r.hullDamage)
    }

    @Test
    fun `shield without armor`() {
        val r = DamagePipeline.apply(100, shieldReductionPercent = 20, hullArmor = 0)
        assertEquals(80, r.hullDamage)
    }

    @Test
    fun `armor without shield`() {
        val r = DamagePipeline.apply(100, shieldReductionPercent = 0, hullArmor = 5)
        assertEquals(95, r.hullDamage)
    }

    @Test
    fun `damage never goes below zero`() {
        val r = DamagePipeline.apply(3, shieldReductionPercent = 50, hullArmor = 10)
        // 3 → 1 (щит 50%) → 0 (броня 10 съедает остаток)
        assertEquals(0, r.afterArmor, "броня не уводит урон в минус")
        assertEquals(0, r.hullDamage, "в корпус приходит 0, а не лечение")
    }

    @Test
    fun `shield reduction is capped`() {
        val r = DamagePipeline.apply(100, shieldReductionPercent = 500, hullArmor = 0)
        assertEquals(
            100 - 100 * DamagePipeline.MAX_REDUCTION / 100, r.hullDamage,
            "за пределом MAX_REDUCTION щит не становится неуязвимостью",
        )
    }

    @Test
    fun `negative incoming is healing and passes through untouched`() {
        val r = DamagePipeline.apply(-50, shieldReductionPercent = 50, hullArmor = 10)

        assertEquals(-50, r.hullDamage, "явный heal не режется ни щитом, ни бронью")
        assertEquals(0, r.shieldAbsorbed)
    }

    @Test
    fun `zero damage stays zero`() {
        val r = DamagePipeline.apply(0, shieldReductionPercent = 50, hullArmor = 5)
        assertEquals(0, r.hullDamage)
    }

    @Test
    fun `modules absorb after hull armor`() {
        val r = DamagePipeline.apply(
            incoming = 100,
            shieldReductionPercent = 10,
            hullArmor = 2,
            moduleArmor = 8,
        )

        assertEquals(90, r.afterShield)
        assertEquals(88, r.afterArmor)
        assertEquals(80, r.afterModules, "прочие модули сняли ещё 8")
    }

    @Test
    fun `single point of damage with big armor is fully absorbed`() {
        val r = DamagePipeline.apply(1, shieldReductionPercent = 0, hullArmor = 100)
        assertEquals(0, r.hullDamage, "1 урона против брони 100 — ноль, не минус")
    }

    // --- сопротивление типа урона (решение 2026-10-24) ---

    @Test
    fun `type resistance applies between shield and armor`() {
        // Щит 10% → 90, сопротивление 20% → 72, броня 2 → 70
        val r = DamagePipeline.apply(
            incoming = 100,
            shieldReductionPercent = 10,
            hullArmor = 2,
            typeResistancePercent = 20,
        )

        assertEquals(72, r.afterShield, "щит и сопротивление типа")
        assertEquals(70, r.afterArmor, "затем плоская броня")
        assertEquals(70, r.hullDamage)
    }

    @Test
    fun `zero resistance changes nothing`() {
        val withZero = DamagePipeline.apply(100, 10, 2, typeResistancePercent = 0)
        val without = DamagePipeline.apply(100, 10, 2)
        assertEquals(without.hullDamage, withZero.hullDamage)
    }

    @Test
    fun `different damage types give different results for same hull`() {
        val kinetic = DamagePipeline.apply(100, 0, 2, typeResistancePercent = 10)
        val explosive = DamagePipeline.apply(100, 0, 2, typeResistancePercent = 5)

        assertEquals(88, kinetic.hullDamage, "100 − 10% = 90, − 2 = 88")
        assertEquals(93, explosive.hullDamage, "100 − 5% = 95, − 2 = 93")
    }

    @Test
    fun `resistance cannot exceed the cap`() {
        val r = DamagePipeline.apply(100, 0, 0, typeResistancePercent = 500)
        assertEquals(
            100 - 100 * DamagePipeline.MAX_REDUCTION / 100, r.hullDamage,
            "сопротивление ограничено MAX_REDUCTION, иначе корпус станет неуязвимым",
        )
    }

    @Test
    fun `resistance and shield together cannot heal`() {
        // 2 → 1 (щит 50%) → 1 (сопротивление 50% от 1 = 0 при целочисленном делении).
        // Главное утверждение: урон не уходит в минус и не лечит.
        val r = DamagePipeline.apply(
            2, shieldReductionPercent = 50, hullArmor = 0, typeResistancePercent = 50,
        )
        assertTrue(r.hullDamage >= 0, "урон никогда не становится отрицательным")
        assertTrue(r.hullDamage <= 2, "урон не вырос от редукции")
    }
}
