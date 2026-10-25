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
 *  - `TravelTo → DockAt` (при dist < LANDING_ZONE_RADIUS) / фиксация initialDistance;
 *  - `DockAt → Landing` (untilTick = tick + HANGAR_LANDING_TICKS);
 *  - `WaitAt → TravelTo` (другая цель) / продление WaitAt, если других нет;
 *  - `Landing/WaitInHangar/Takeoff` — pass-through (управляет SystemSession);
 *  - прочее (в т.ч. FleeFrom, когда угрозы нет) → новая цель TravelTo.
 *
 * score: базовый торговый интерес. Высокий, когда нет угрозы (flee перебивает высоким score).
 */
object TradeConsideration : Consideration {

    // TD-81 DEBUG: временное логирование для диагностики цикла Takeoff ↔ Landing
    private val DEBUG_LANDING_ZONE = System.getProperty("oncraft.debug.landingZone", "false").toBoolean()

    override val type = ConsiderationType.TRADE

    override fun score(ctx: NpcContext): Float {
        // Flee перебивает; если в flee — торговый интерес подавлен.
        if (ctx.fleeing) return 0f

        var score = 0.5f

        // Бедный NPC ищет заработок активнее: ниже 100 кредитов «на ремонт не хватает».
        if (ctx.credits < NpcStateThresholds.POOR_CREDITS) {
            score *= NpcStateThresholds.POOR_TRADE_MULTIPLIER
        } else if (ctx.credits > NpcStateThresholds.RICH_CREDITS) {
            // Богатому заработок перестаёт быть мотивом, но торговлю не бросает.
            score *= NpcStateThresholds.RICH_TRADE_MULTIPLIER
        }

        // Опытный торговец охотнее идёт по маршруту.
        if (ctx.skill(NpcStateThresholds.SKILL_TRADING) >= NpcStateThresholds.SKILLED_THRESHOLD) {
            score *= NpcStateThresholds.SKILLED_TRADE_MULTIPLIER
        }

        // Под угрозой торговля не должна перебивать бегство.
        // Без этого ограничения множитель «бедный» (×1.5) поднимал TRADE выше
        // FLEE у роли TRADER (веса 1.0 против 0.8), и перепуганный торговец
        // спокойно летел к станции мимо пирата.
        return score.coerceAtMost(NpcStateThresholds.TRADE_MAX_UNDER_THREAT)
    }

    override fun propose(ctx: NpcContext): NpcGoal? = proposeInternal(ctx)

    private fun proposeInternal(ctx: NpcContext): NpcGoal? {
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
                    // TD-81 (Landing Zone): посадка в радиусе зоны (не точный догон).
                    if (dist < NpcAiMath.LANDING_ZONE_RADIUS) {
                        // TD-81 DEBUG: логируем триггер Landing
                        if (DEBUG_LANDING_ZONE) {
                            val role = ctx.self.role
                            println("[t=${ctx.tick}] LANDING TRIGGER: ${ship.shipId.take(8)} role=$role " +
                                "goal=TravelTo obj=${goal.objectId} dist=${dist.toInt()} pos=(${ship.positionFloat})")
                        }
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
