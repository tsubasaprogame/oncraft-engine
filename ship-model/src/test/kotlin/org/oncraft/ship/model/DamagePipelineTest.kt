package org.oncraft.ship.model

import kotlin.test.Test
import kotlin.test.assertEquals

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
}
