package org.oncraft.combat.model.ai

import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.StarSystem
import org.oncraft.world.model.NpcGoal
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * TD-81 (этап 6.3): порт патрульной логики из `NpcBehavior.decidePatrol` (1:1, без улучшений).
 *
 * Воспроизводит:
 *  - `Idle → Patrol(waypoints)` (3-5 случайных точек вокруг центра);
 *  - `Patrol → Patrol` (циклический обход, состояние хранится в goal);
 *  - иначе → `Idle`.
 *
 * Patrol уступает при близкой враждебной угрозе: score снижается до 0.3, поэтому
 * weighted Patrol 0.18 проигрывает weighted Flee 0.27.
 */
object PatrolConsideration : Consideration {

    /** Безопасный радиус вокруг центра системы (как в decidePatrol). */
    const val SYSTEM_RADIUS: Int = 1000

    override val type = ConsiderationType.PATROL

    override fun score(ctx: NpcContext): Float {
        var score = if (hasNearbyHostile(ctx)) 0.3f else 1.0f

        // Опытный пилот охотнее идёт в патруль: это его работа, и он её умеет.
        if (ctx.skill(NpcStateThresholds.SKILL_PILOTING) >= NpcStateThresholds.SKILLED_THRESHOLD) {
            score *= NpcStateThresholds.SKILLED_PATROL_MULTIPLIER
        }

        // Раненый патрульный отступает, а не продолжает обход.
        if ((ctx.hpFraction ?: 1f) < NpcStateThresholds.WOUNDED_HP_FRACTION) {
            score *= NpcStateThresholds.WOUNDED_PURSUE_MULTIPLIER
        }

        return score
    }

    private fun hasNearbyHostile(ctx: NpcContext): Boolean =
        ctx.nearby.any { other ->
            other.shipId != ctx.self.ship.shipId &&
                ctx.hostile(ctx.self.ship.faction, other.faction) &&
                NpcAiMath.distance(
                    ctx.self.ship.positionFloat.first,
                    ctx.self.ship.positionFloat.second,
                    other.positionFloat.first,
                    other.positionFloat.second
                ) < FleeConsideration.THREAT_RADIUS
        }

    override fun propose(ctx: NpcContext): NpcGoal? = when (val goal = ctx.self.state.goal) {
        is NpcGoal.Idle -> {
            val count = ctx.rng.nextInt(3, 6)
            val waypoints = generatePatrolWaypoints(ctx.system, count, ctx.rng)
            NpcGoal.Patrol(waypoints)
        }
        is NpcGoal.Patrol -> goal
        else -> NpcGoal.Idle
    }

    override fun canOwn(goal: NpcGoal): Boolean =
        goal is NpcGoal.Patrol || goal == NpcGoal.Idle

    /** 1:1 с NpcBehavior.generatePatrolWaypoints. */
    private fun generatePatrolWaypoints(
        systemMap: StarSystem,
        count: Int,
        rng: Random
    ): List<Coordinates> {
        val waypoints = mutableListOf<Coordinates>()
        repeat(count) {
            val angle = rng.nextDouble(0.0, 2 * PI)
            val radius = rng.nextDouble(200.0, SYSTEM_RADIUS.toDouble())
            val x = (radius * cos(angle)).toInt()
            val y = (radius * sin(angle)).toInt()
            waypoints.add(Coordinates(x, y))
        }
        return waypoints
    }
}
