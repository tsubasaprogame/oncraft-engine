package org.oncraft.combat.model.ai

import org.oncraft.world.model.NpcGoal
import org.oncraft.world.model.NpcRole
import kotlin.math.sqrt

/**
 * TD-81 (этап 6.4): порт пиратской логики из `NpcBehavior.decidePirate` (1:1, без улучшений).
 *
 * Воспроизводит:
 *  - gate `raidTendency >= RAID_TENDENCY_THRESHOLD` (мирный пират не охотится);
 *  - поиск одинокого TRADER в SCAN_RADIUS (без PATROL/ALLY в ESCORT_RADIUS);
 *  - установку `Pursue(target, untilTick = tick + PURSUE_TIMEOUT)`;
 *  - в `Pursue`: цель исчезла / `dist < CATCH_DISTANCE` (catch + WaitAt 30) /
 *    `dist > SCAN_RADIUS*PURSUE_ABORT_FACTOR` / outsideBounds / timeout → новая цель или TravelTo;
 *  - fallback на торговый цикл = низкий score у Pursue → TradeConsideration выигрывает.
 *
 * Полностью чистая функция: состояние (`Pursue.untilTick`) хранится в goal.
 */
object PursueConsideration : Consideration {

    const val SCAN_RADIUS: Double = 300.0
    const val CATCH_DISTANCE: Double = 50.0
    const val ESCORT_RADIUS: Double = 250.0
    const val PURSUE_TIMEOUT: Long = 300L
    const val PURSUE_ABORT_FACTOR: Double = 1.5
    const val PURSUE_BOUNDS_MARGIN: Double = 50.0
    const val RAID_TENDENCY_THRESHOLD: Float = 0.5f

    /** TD-81 fix (Баг 2): cooldown после catch — пират не возвращается к жертве сразу. */
    const val CATCH_COOLDOWN: Long = 60L

    private const val PIRATE_WAIT_OBJECT = "__pirate_wait__"

    override val type = ConsiderationType.PURSUE

    override fun score(ctx: NpcContext): Float {
        val state = ctx.self.state
        val candidate = findLoneTrader(ctx)
        logReputationDiagnostic(ctx, candidate)

        // TD-80: raidTendency fallback удалён — все NPC имеют factionOpinions из witness system.
        // Если репутация отсутствует — используем default opinion = 0 (neutral).

        // TD-80/3c: не атакуем друзей — репутация > NEUTRAL_THRESHOLD
        val targetShip = candidate?.let { targetId -> ctx.nearby.find { it.shipId == targetId } }
        val opinion = targetShip?.faction?.let { ctx.reputation.factionReputation[it] } ?: 0
        if (opinion > NpcAiMath.NEUTRAL_THRESHOLD) return 0f

        // TD-81 fix (Баг 2): во время cooldown после catch не выбираем Pursue —
        // иначе NpcBrain сразу вернёт Pursue и WaitAt живёт один тик.
        val goal = state.goal
        if (goal is NpcGoal.WaitAt && ctx.tick < goal.untilTick) return 0f

        val base = if (goal is NpcGoal.Pursue) {
            // Уже преследуем — актуальность высокая (продолжаем/переоцениваем в propose).
            1.0f
        } else {
            if (candidate != null) 1.0f else 0f
        }
        if (base == 0f) return 0f

        var score = base

        // Раненый не лезет в драку: с 30% HP преследование почти бессмысленно,
        // а FleeConsideration в это время растёт в 2.5 раза.
        val wounded = (ctx.hpFraction ?: 1f) < NpcStateThresholds.WOUNDED_HP_FRACTION
        if (wounded) score *= NpcStateThresholds.WOUNDED_PURSUE_MULTIPLIER

        // Опытный пилот увереннее идёт в бой.
        if (ctx.skill(NpcStateThresholds.SKILL_PILOTING) >= NpcStateThresholds.SKILLED_THRESHOLD) {
            score *= NpcStateThresholds.SKILLED_PURSUE_MULTIPLIER
        }

        return score
    }

    override fun propose(ctx: NpcContext): NpcGoal? {
        val state = ctx.self.state
        val ship = ctx.self.ship
        val tick = ctx.tick

        val current = state.goal
        if (current is NpcGoal.Pursue) {
            val victim = ctx.systemState.findShip(current.shipId)
            if (victim == null) return pickTravel(ctx)
            val d = distanceBetween(ship, victim.positionFloat.first, victim.positionFloat.second)
            if (d < CATCH_DISTANCE) {
                // Заглушка: без урона, только лог (1:1 с decidePirate).
                val cooldownUntil = tick + CATCH_COOLDOWN
                println("[PIRATE-${ship.shipId}] caught [${current.shipId}] cooldownUntil=$cooldownUntil tick=$tick")
                // TD-81 fix (Баг 2): cooldown — не возвращаться к этой же жертве сразу.
                return NpcGoal.WaitAt(PIRATE_WAIT_OBJECT, untilTick = cooldownUntil)
            }
            val tooFar = d > SCAN_RADIUS * PURSUE_ABORT_FACTOR
            val outOfBounds = outsideBounds(ship, ctx)
            if (tooFar || outOfBounds || tick >= current.untilTick) {
                val next = if (outOfBounds) null else findLoneTrader(ctx)
                if (next == null) return pickTravel(ctx)
                return NpcGoal.Pursue(next, untilTick = tick + PURSUE_TIMEOUT)
            }
            return current
        }

        val prey = findLoneTrader(ctx)
        if (prey != null) return NpcGoal.Pursue(prey, untilTick = tick + PURSUE_TIMEOUT)

        // Нет жертвы → торговый цикл делает TradeConsideration (низкий score здесь).
        return null
    }

    override fun canOwn(goal: NpcGoal): Boolean = goal is NpcGoal.Pursue

    private fun logReputationDiagnostic(ctx: NpcContext, targetId: String?) {
        if (!ReputationDebugLog.enabled()) return
        val opinion = ((ctx.reputation.factionReputation.values.firstOrNull() ?: 0) * 0.6 +
            (targetId?.let { ctx.reputation.personalReputation[it] } ?: 0) * 0.4).toInt()
        ReputationDebugLog.log(
            "[ReputationDebug] pursue id=${ctx.self.ship.shipId} target=${targetId ?: "none"} " +
                "effectiveOpinion=$opinion HOSTILE_THRESHOLD=${NpcAiMath.HOSTILE_THRESHOLD} " +
                "would_pursue=${targetId != null}",
            tick = ctx.tick
        )
    }

    // ---- helpers (1:1 с приватными хелперами NpcBehavior) ----

    /** Случайная торговая точка для пирата (или Idle, если нет) — 1:1 pickPirateTravelTarget. */
    private fun pickTravel(ctx: NpcContext): NpcGoal {
        val target = ctx.system.hangarObjectIds().randomOrNull(ctx.rng) ?: return NpcGoal.Idle
        val startDist = distanceToObject(ctx.self.ship, target, ctx)
        return NpcGoal.TravelTo(target, initialDistance = startDist)
    }

    /** Одинокий TRADER в SCAN_RADIUS без PATROL/ALLY рядом (1:1 findLoneTrader). */
    private fun findLoneTrader(ctx: NpcContext): String? {
        val pirate = ctx.self.ship
        val pirateRole = NpcRole.PIRATE
        val traders = ctx.nearby.filter { other ->
            other.shipId != pirate.shipId && roleOf(other, ctx) == NpcRole.TRADER
        }
        for (trader in traders) {
            val d = distanceBetween(pirate, trader.positionFloat.first, trader.positionFloat.second)
            if (d > SCAN_RADIUS) continue
            if (isEscorted(trader, ctx)) continue
            if (isReservedByOther(trader.shipId, pirate.shipId, ctx)) continue
            return trader.shipId
        }
        return null
    }

    /**
     * TD-86: занята ли цель другим пиратом (convergence fix).
     *
     * Читает reservation из [NpcState] жертвы. Если reservedBy != selfId
     * и reservation не протухла — цель занята, пропускаем.
     *
     * Игрок сюда не попадает: у него нет NpcState → registry.getState вернёт null
     * → хелпер вернёт false → пираты свободно преследуют игрока.
     */
    private fun isReservedByOther(targetId: String, selfId: String, ctx: NpcContext): Boolean {
        val state = ctx.registry?.getState(targetId) ?: return false
        val reservedBy = state.reservedBy ?: return false
        val until = state.reservationExpiresTick ?: return false
        if (until <= ctx.tick) return false
        return reservedBy != selfId
    }

    /** Есть ли рядом с торговцем PATROL/ALLY (1:1 isEscorted). */
    private fun isEscorted(trader: org.oncraft.system.state.ShipInSpace, ctx: NpcContext): Boolean {
        return ctx.nearby.any { other ->
            if (other.shipId == trader.shipId) return@any false
            val role = roleOf(other, ctx)
            if (role != NpcRole.PATROL && role != NpcRole.ALLY) return@any false
            val d = distanceBetween(trader, other.positionFloat.first, other.positionFloat.second)
            d < ESCORT_RADIUS
        }
    }

    private fun roleOf(ship: org.oncraft.system.state.ShipInSpace, ctx: NpcContext): NpcRole =
        ctx.roleOf(ship.shipId) ?: NpcRole.fromControllerType(ship.controller)

    private fun outsideBounds(ship: org.oncraft.system.state.ShipInSpace, ctx: NpcContext): Boolean {
        val (x, y) = ship.positionFloat
        return x < -PURSUE_BOUNDS_MARGIN || y < -PURSUE_BOUNDS_MARGIN ||
            x > ctx.system.width + PURSUE_BOUNDS_MARGIN || y > ctx.system.height + PURSUE_BOUNDS_MARGIN
    }

    private fun distanceToObject(
        ship: org.oncraft.system.state.ShipInSpace,
        objectId: String,
        ctx: NpcContext
    ): Double? {
        val pos = ctx.system.positionOf(objectId, ctx.tick) ?: return null
        return distanceBetween(ship, pos.x.toFloat(), pos.y.toFloat())
    }

    private fun distanceBetween(ship: org.oncraft.system.state.ShipInSpace, x: Float, y: Float): Double {
        val dx = (x - ship.positionFloat.first).toDouble()
        val dy = (y - ship.positionFloat.second).toDouble()
        return sqrt(dx * dx + dy * dy)
    }
}
