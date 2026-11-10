package org.oncraft.ui.desktop

import kotlin.test.Test
import kotlin.test.assertNotEquals

class HitFlashRestartTest {

    @Test
    fun `two consecutive equal damage events have different restart keys`() {
        val first = hitFlashRestartKey(damageEventCounter = 1, combatLastDamage = 8)
        val second = hitFlashRestartKey(damageEventCounter = 2, combatLastDamage = 8)

        assertNotEquals(first, second)
    }

    @Test
    fun `zero damage still restarts effect to reset flash`() {
        val damage = hitFlashRestartKey(damageEventCounter = 2, combatLastDamage = 8)
        val reset = hitFlashRestartKey(damageEventCounter = 2, combatLastDamage = 0)

        assertNotEquals(damage, reset)
    }
}
