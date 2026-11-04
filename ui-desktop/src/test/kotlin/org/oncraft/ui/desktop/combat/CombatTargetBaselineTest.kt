package org.oncraft.ui.desktop.combat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CombatTargetBaselineTest {

    @Test
    fun `target selection establishes baseline before first shot`() {
        val baseline = syncCombatTargetBaseline(
            previousTargetId = null,
            previousTargetHp = null,
            currentTargetId = "pirate-a",
            currentTargetHp = 80,
        )

        assertEquals(80, baseline)
        assertEquals(
            CombatHitFeedback(hullDamage = 8, sound = CombatHitSound.HIT),
            resolveCombatHitFeedback(previousHullHp = baseline, currentHullHp = 72),
        )
    }

    @Test
    fun `simultaneous first target and shot does not invent damage`() {
        val baseline = syncCombatTargetBaseline(
            previousTargetId = null,
            previousTargetHp = null,
            currentTargetId = "pirate-a",
            currentTargetHp = 72,
        )

        assertEquals(
            CombatHitFeedback(hullDamage = 0, sound = null),
            resolveCombatHitFeedback(previousHullHp = baseline, currentHullHp = 72),
        )
    }

    @Test
    fun `target switch cannot compare different ships or emit false explosion`() {
        val baseline = syncCombatTargetBaseline(
            previousTargetId = "pirate-a",
            previousTargetHp = 80,
            currentTargetId = "pirate-b",
            currentTargetHp = 0,
        )

        assertEquals(0, baseline)
        assertEquals(
            CombatHitFeedback(hullDamage = 0, sound = null),
            resolveCombatHitFeedback(previousHullHp = baseline, currentHullHp = 0),
        )
    }

    @Test
    fun `clearing and reselecting target resets baseline`() {
        val cleared = syncCombatTargetBaseline(
            previousTargetId = "pirate-a",
            previousTargetHp = 80,
            currentTargetId = null,
            currentTargetHp = null,
        )
        assertNull(cleared)

        val reselected = syncCombatTargetBaseline(
            previousTargetId = null,
            previousTargetHp = cleared,
            currentTargetId = "pirate-a",
            currentTargetHp = 70,
        )
        assertEquals(70, reselected)
        assertEquals(
            CombatHitFeedback(hullDamage = 8, sound = CombatHitSound.HIT),
            resolveCombatHitFeedback(previousHullHp = reselected, currentHullHp = 62),
        )
    }
}
