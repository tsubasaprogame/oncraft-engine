package org.oncraft.combat.model.ai

import org.oncraft.combat.model.NpcBehavior
import org.oncraft.world.model.DockReason
import org.oncraft.world.model.NpcGoal
import kotlin.math.sqrt

/**
 * TD-81 (этап 6.2): порт торговой логики из `NpcBehavior.decideTrader` (1:1, без улучшений).
 *
 * Воспроизводит переходы (когда flee не активен):
 *  - `Idle → TravelTo` (цель из hangarObjectIds, + initialDistance);
 *  - `TravelTo → DockAt` (при dist < landingTriggerDist) / фиксация initialDistance;
 *  - `DockAt → Landing` (untilTick = tick + HANGAR_LANDING_TICKS);
 *  - `WaitAt → TravelTo` (другая цель) / продление WaitAt, если других нет;
 *  - `Landing/WaitInHangar/Takeoff` — pass-through (управляет SystemSession);
 *  - прочее (в т.ч. FleeFrom, когда угрозы нет) → новая цель TravelTo.
 *
 * score: базовый торговый интерес. Высокий, когда нет угрозы (flee перебивает высоким score).
 */
object TradeConsideration : Consideration {

    override val type = ConsiderationType.TRADE

    override fun score(ctx: NpcContext): Float {
        // Flee перебивает; если в flee — торговый интерес подавлен.
        if (ctx.fleeing) return 0f
        return 0.5f
    }

    override fun propose(ctx: NpcContext): NpcGoal? {
        val ship = ctx.self.ship
        val state = ctx.self.state

        // Если был в flee, а угрозы больше нет → новая торговая цель (1:1 с decideTrader).
        if (state.goal is NpcGoal.FleeFrom) {
            val target = tradeTargets(ctx).randomOrNull(ctx.rng) ?: return NpcGoal.Idle
            val startDist = distanceToTarget(ship, target, ctx)
            return NpcGoal.TravelTo(target, initialDistance = startDist)
        }

        return when (val goal = state.goal) {
            is NpcGoal.Idle -> {
                val target = tradeTargets(ctx).randomOrNull(ctx.rng) ?: return NpcGoal.Idle
                val startDist = distanceToTarget(ship, target, ctx)
                NpcGoal.TravelTo(target, initialDistance = startDist)
            }

            is NpcGoal.TravelTo -> {
                val dist = distanceToObject(ship, goal.objectId, ctx) ?: return NpcGoal.Idle
                if (goal.initialDistance == null) return goal.copy(initialDistance = dist)
                if (ctx.self.role == org.oncraft.world.model.NpcRole.CIVILIAN) {
                    // 1:1 с decideCivilian: dist < 50 → WaitAt (600-900 тиков).
                    if (dist < 50.0) {
                        NpcGoal.WaitAt(goal.objectId, untilTick = ctx.tick + ctx.rng.nextInt(600, 901))
                    } else {
                        goal
                    }
                } else {
                    // 1:1 с decideTrader: dist < landingTriggerDist → DockAt.
                    if (dist < landingTriggerDist(ship)) {
                        NpcGoal.DockAt(goal.objectId, reason = DockReason.TRADE)
                    } else {
                        goal
                    }
                }
            }

            is NpcGoal.DockAt ->
                NpcGoal.Landing(goal.stationId, untilTick = ctx.tick + NpcBehavior.HANGAR_LANDING_TICKS)

            is NpcGoal.Landing -> goal
            is NpcGoal.WaitInHangar -> goal
            is NpcGoal.Takeoff -> goal

            is NpcGoal.WaitAt -> {
                if (ctx.tick >= goal.untilTick) {
                    val others = tradeTargets(ctx).filter { it != goal.objectId }
                    val target = others.randomOrNull(ctx.rng)
                    if (target == null) {
                        val waitTime = if (ctx.self.role == org.oncraft.world.model.NpcRole.CIVILIAN) {
                            ctx.rng.nextInt(600, 901)
                        } else {
                            ctx.rng.nextInt(180, 301)
                        }
                        NpcGoal.WaitAt(goal.objectId, untilTick = ctx.tick + waitTime)
                    } else {
                        val startDist = distanceToTarget(ship, target, ctx)
                        NpcGoal.TravelTo(target, initialDistance = startDist)
                    }
                } else {
                    goal
                }
            }

            else -> NpcGoal.Idle
        }
    }

    override fun canOwn(goal: NpcGoal): Boolean = when (goal) {
        is NpcGoal.Idle, is NpcGoal.TravelTo, is NpcGoal.DockAt,
        is NpcGoal.Landing, is NpcGoal.WaitInHangar, is NpcGoal.Takeoff, is NpcGoal.WaitAt -> true
        else -> false
    }

    /** Пул целей: TRADER = объекты с ангаром; CIVILIAN = планеты + луны (1:1 с decideCivilian). */
    private fun tradeTargets(ctx: NpcContext): List<String> = when (ctx.self.role) {
        org.oncraft.world.model.NpcRole.CIVILIAN ->
            ctx.system.planets.map { it.id } + ctx.system.allMoons().map { it.id }
        else -> ctx.system.hangarObjectIds()
    }

    private fun landingTriggerDist(ship: org.oncraft.system.state.ShipInSpace): Double {
        val speed = ship.velocity.magnitude.coerceAtLeast(0.1)
        return (speed * NpcBehavior.HANGAR_LANDING_TICKS + 10.0).coerceAtLeast(50.0)
    }

    private fun distanceToObject(
        ship: org.oncraft.system.state.ShipInSpace,
        objectId: String,
        ctx: NpcContext
    ): Double? {
        val pos = ctx.system.positionOf(objectId, ctx.tick) ?: return null
        return distanceToPoint(ship, pos.x.toFloat(), pos.y.toFloat())
    }

    private fun distanceToTarget(
        ship: org.oncraft.system.state.ShipInSpace,
        targetId: String,
        ctx: NpcContext
    ): Double? = distanceToObject(ship, targetId, ctx)

    private fun distanceToPoint(ship: org.oncraft.system.state.ShipInSpace, x: Float, y: Float): Double {
        val dx = (x - ship.positionFloat.first).toDouble()
        val dy = (y - ship.positionFloat.second).toDouble()
        return sqrt(dx * dx + dy * dy)
    }
}
