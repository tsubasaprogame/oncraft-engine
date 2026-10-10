package org.oncraft.combat.model.ai

import org.oncraft.world.model.NpcGoal

/**
 * TD-81 (этап 6.1): ЗАГЛУШКИ considerations.
 *
 * Все возвращают score = 0 (не актуально) и propose = null.
 * Наполняются по одному в этапах 6.2–6.4 (по одной роли за раз).
 * Пока NpcBrain.decide на них всегда возвращает NpcGoal.Idle.
 */

object TradeConsideration : Consideration {
    override val type = ConsiderationType.TRADE
    override fun score(ctx: NpcContext): Float = 0f
    override fun propose(ctx: NpcContext): NpcGoal? = null
}

object FleeConsideration : Consideration {
    override val type = ConsiderationType.FLEE
    override fun score(ctx: NpcContext): Float = 0f
    override fun propose(ctx: NpcContext): NpcGoal? = null
}

object PursueConsideration : Consideration {
    override val type = ConsiderationType.PURSUE
    override fun score(ctx: NpcContext): Float = 0f
    override fun propose(ctx: NpcContext): NpcGoal? = null
}

object PatrolConsideration : Consideration {
    override val type = ConsiderationType.PATROL
    override fun score(ctx: NpcContext): Float = 0f
    override fun propose(ctx: NpcContext): NpcGoal? = null
}

object DefendConsideration : Consideration {
    override val type = ConsiderationType.DEFEND
    /** Q4: заглушка до боевой системы. */
    override fun score(ctx: NpcContext): Float = 0f
    override fun propose(ctx: NpcContext): NpcGoal? = null
}

object IdleConsideration : Consideration {
    override val type = ConsiderationType.IDLE
    override fun score(ctx: NpcContext): Float = 0f
    override fun propose(ctx: NpcContext): NpcGoal? = NpcGoal.Idle
}
