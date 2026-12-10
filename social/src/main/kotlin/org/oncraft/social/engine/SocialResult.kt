package org.oncraft.social.engine

import org.oncraft.social.model.SocialActionId
import org.oncraft.stat.model.StatDelta

/**
 * Результат разрешения социального действия.
 *
 * Immutable. Дельты не применены — применяет вызывающий (SocialAdapter).
 * Это позволяет SocialEngine оставаться stateless и детерминированным.
 *
 * @param action            какое действие
 * @param actorId           кто выполнил
 * @param targetId          на кого направлено (null для target-free действий)
 * @param costDeltas        цена (energy/bid), применяется к actor
 * @param selfEffectDeltas  эффекты SELF, применяется к actor
 * @param targetEffectDeltas эффекты TARGET, применяется к targetId
 * @param witnesses         кто был свидетелем (id) — пусто если не поймали
 * @param caughtFlag        имя флага, если свидетелей ≥ requiredWitnesses
 * @param atTick            игровой тик
 */
data class SocialResult(
    val action: SocialActionId,
    val actorId: String,
    val targetId: String?,
    val costDeltas: List<StatDelta>,
    val selfEffectDeltas: List<StatDelta>,
    val targetEffectDeltas: List<StatDelta>,
    val witnesses: List<String>,
    val caughtFlag: String?,
    val atTick: Long
) {
    /** Применён ли флаг (поймали с поличным). */
    val wasCaught: Boolean
        get() = caughtFlag != null
}
