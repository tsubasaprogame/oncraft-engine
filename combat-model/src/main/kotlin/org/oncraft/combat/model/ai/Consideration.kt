package org.oncraft.combat.model.ai

import org.oncraft.world.model.NpcGoal

/**
 * TD-81 (Utility AI, этап 6.1): независимое «рассмотрение» ситуации.
 *
 * Чистая функция от [NpcContext]:
 *  - [score] — актуальность сейчас, [0..1]; 0 = не актуально;
 *  - [propose] — действие, если это рассмотрение победило в [NpcBrain].
 *
 * Реализации — `object` (singleton), без DI: все зависимости идут через [NpcContext] (Q1).
 */
interface Consideration {
    val type: ConsiderationType

    /** Актуальность сейчас, [0..1]. 0 = не актуально. */
    fun score(ctx: NpcContext): Float

    /** Действие, если рассмотрение победило. null — не может предложить goal. */
    fun propose(ctx: NpcContext): NpcGoal?

    /**
     * Принадлежит ли goal этому рассмотрению (для гистерезиса Q2/Q3).
     * По умолчанию false — заглушки ничего не «владеют».
     */
    fun canOwn(goal: NpcGoal): Boolean = false
}
