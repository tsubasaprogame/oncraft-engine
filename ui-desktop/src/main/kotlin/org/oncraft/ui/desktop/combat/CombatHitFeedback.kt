package org.oncraft.ui.desktop.combat

internal enum class CombatHitSound { HIT, EXPLOSION }

internal data class CombatHitFeedback(
    val hullDamage: Int,
    val sound: CombatHitSound?,
)

internal fun syncCombatTargetBaseline(
    previousTargetId: String?,
    previousTargetHp: Int?,
    currentTargetId: String?,
    currentTargetHp: Int?,
): Int? = when {
    currentTargetId == null -> null
    previousTargetId == currentTargetId -> previousTargetHp
    else -> currentTargetHp
}

internal fun resolveCombatHitFeedback(
    previousHullHp: Int?,
    currentHullHp: Int?,
): CombatHitFeedback {
    val hullDamage = if (previousHullHp == null || currentHullHp == null) {
        0
    } else {
        (previousHullHp - currentHullHp).coerceAtLeast(0)
    }
    val sound = when {
        hullDamage == 0 || currentHullHp == null -> null
        currentHullHp <= 0 -> CombatHitSound.EXPLOSION
        else -> CombatHitSound.HIT
    }
    return CombatHitFeedback(hullDamage, sound)
}
