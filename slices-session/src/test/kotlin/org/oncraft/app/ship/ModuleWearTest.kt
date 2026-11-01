package org.oncraft.app.ship

import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Износ модулей при форсаже (решение 2026-10-21).
 *
 * Правило владельца проекта: износ идёт **только когда энергии больше 100%**.
 * Недокорм — это осознанный выбор сэкономить энергию, наказывать его износом
 * было бы странно. При 0 прочности модуль ломается и перестаёт работать.
 */
class ModuleWearTest {

    private fun weapon(allocation: Int = 100, enabled: Boolean = true) =
        Slot(type = SlotType.WEAPON, index = 0)
            .withModule("laser_mk1")
            .withAllocation(allocation)
            .withEnabled(enabled)

    @Test
    fun `no wear at nominal allocation`() {
        assertEquals(0, LoadoutRules.wearPerTick(weapon(100), wearRate = 4))
    }

    @Test
    fun `no wear when underpowered`() {
        // Сознательная экономия энергии не должна ломать модуль.
        assertEquals(0, LoadoutRules.wearPerTick(weapon(50), wearRate = 4))
        assertEquals(0, LoadoutRules.wearPerTick(weapon(10), wearRate = 4))
    }

    @Test
    fun `no wear when disabled`() {
        assertEquals(0, LoadoutRules.wearPerTick(weapon(200, enabled = false), wearRate = 4))
    }

    @Test
    fun `full wear at double overdrive`() {
        assertEquals(4, LoadoutRules.wearPerTick(weapon(200), wearRate = 4))
    }

    @Test
    fun `half wear at 150 percent`() {
        assertEquals(2, LoadoutRules.wearPerTick(weapon(150), wearRate = 4))
    }

    @Test
    fun `zero wear rate means the module never degrades`() {
        assertEquals(0, LoadoutRules.wearPerTick(weapon(200), wearRate = 0))
    }

    @Test
    fun `broken module is detected at zero durability`() {
        assertTrue(LoadoutRules.isBroken(0), "durability 0 = broken")
        assertTrue(LoadoutRules.isBroken(-5), "negative is still broken")
        assertFalse(LoadoutRules.isBroken(1), "one point left is still working")
        assertFalse(LoadoutRules.isBroken(null), "untracked durability is not broken")
    }

    @Test
    fun `wear accumulates until the module breaks`() {
        // Модуль с прочностью 4 при wearRate 4 на 200% живёт ровно один такт.
        var durability: Int = 4
        var ticks = 0
        while (!LoadoutRules.isBroken(durability) && ticks < 100) {
            durability = (durability - LoadoutRules.wearPerTick(weapon(200), 4)).coerceAtLeast(0)
            ticks++
        }

        assertTrue(LoadoutRules.isBroken(durability))
        assertEquals(1, ticks, "durability 4 with wear 4 takes exactly one tick")
    }
}
