package org.oncraft.ui.desktop.combat

import kotlin.test.Test
import kotlin.test.assertEquals

class CombatHitFeedbackTest {

    @Test
    fun `hull loss produces hit sound and actual hull damage`() {
        assertEquals(
            CombatHitFeedback(hullDamage = 8, sound = CombatHitSound.HIT),
            resolveCombatHitFeedback(previousHullHp = 80, currentHullHp = 72),
        )
    }

    @Test
    fun `lethal hull loss produces explosion`() {
        assertEquals(
            CombatHitFeedback(hullDamage = 80, sound = CombatHitSound.EXPLOSION),
            resolveCombatHitFeedback(previousHullHp = 80, currentHullHp = 0),
        )
    }

    @Test
    fun `unchanged hull produces no popup or sound`() {
        assertEquals(
            CombatHitFeedback(hullDamage = 0, sound = null),
            resolveCombatHitFeedback(previousHullHp = 80, currentHullHp = 80),
        )
    }

    @Test
    fun `missing baseline produces no false hit`() {
        assertEquals(
            CombatHitFeedback(hullDamage = 0, sound = null),
            resolveCombatHitFeedback(previousHullHp = null, currentHullHp = 80),
        )
    }

    @Test
    fun `repair or missing target never becomes damage`() {
        assertEquals(0, resolveCombatHitFeedback(70, 80).hullDamage)
        assertEquals(0, resolveCombatHitFeedback(70, null).hullDamage)
    }
}
