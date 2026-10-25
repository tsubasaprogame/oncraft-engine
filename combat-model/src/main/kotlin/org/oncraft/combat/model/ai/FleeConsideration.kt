package org.oncraft.combat.model.ai

import org.oncraft.combat.model.NpcBehavior
import org.oncraft.world.model.DockReason
import org.oncraft.world.model.NpcGoal
import org.oncraft.world.model.NpcRole
import kotlin.math.sqrt

/**
 * TD-81 (этап 6.2): порт flee-логики из `NpcBehavior.decideTrader` (1:1, без улучшений).
 *
 * Воспроизводит:
 *  - `THREAT_RADIUS = 200`, выход при `× 1.5` (гистерезис через `ctx.fleeing`);
 *  - flee к ближайшему ангару;
 *  - `FleeFrom → DockAt` при `dist < landingTriggerDist`;
 *  - gate: `FactionRegistry.isHostile` (data-driven) + `raidTendency >= RAID_TENDENCY_THRESHOLD`.
 *
 * Чистая функция: состояние (`isFleeing`) НЕ мутирует — флаг синхронизирует
 * `NpcBehavior.update` по выбранному goal.
 */
object FleeConsideration : Consideration {

    // TD-81 DEBUG: временное логирование для диагностики цикла Takeoff ↔ Landing
    private val DEBUG_LANDING_ZONE = System.getProperty("oncraft.debug.landingZone", "false").toBoolean()

    const val THREAT_RADIUS: Double = 200.0
    const val THREAT_EXIT_FACTOR: Double = 1.5
    const val RAID_TENDENCY_THRESHOLD: Float = 0.5f
    const val LANDING_TRIGGER_MARGIN: Double = 10.0

    /** TD-81 (Фикс 1): приоритет jump point для побега, если он ближе этого радиуса. */
    const val JUMP_PREFER_RADIUS: Double = 800.0

    /** TD-81 (Фикс 2): планеты с periodTicks > этого порога считаются «медленными» (посадочными). */
    const val SLOW_PLANET_PERIOD: Long = 2000L
    const val LANDING_TRIGGER_MIN: Double = 50.0

    override val type = ConsiderationType.FLEE

    override fun score(ctx: NpcContext): Float {
        val threat = threatOf(ctx)
        diagnoseThreat(ctx, "freighter--68bb195")
        logReputationDiagnostic(ctx, threat)
        if (threat == null) {
            // Угрозы нет — FLEE должен умереть, даже если NPC уже бежал.
            //
            // Раньше здесь был `0.9f` под лозунгом гистерезиса. С флагом
            // `isFleeing`, который выставляется ПО выбранному goal (см.
            // `NpcBehavior.update`), это давало замкнутый круг: flee держит
            // 0.9 → goal остаётся FleeFrom → `isFleeing` остаётся true →
            // flee снова держит 0.9. С ростом плотности NPC (50 на систему)
            // в петлю попадала вся система — владелец видел «рой».
            //
            // Гистерезис на выходе уже обеспечен радиусом: `threatOf`
            // при `ctx.fleeing` расширяет радиус в `THREAT_EXIT_FACTOR` раз.
            return 0f
        }
        val threatShip = ctx.nearby.find { it.shipId == threat }
        val opinion = threatShip?.faction?.let { ctx.reputation.factionReputation[it] } ?: 0
        val boost = if (opinion < NpcAiMath.HOSTILE_THRESHOLD) 1.5f else 1.0f
        val base = 0.9f * boost

        // Раненый убегает заметно охотнее: с 30% HP остаётся один-два удара.
        val wounded = (ctx.hpFraction ?: 1f) < NpcStateThresholds.WOUNDED_HP_FRACTION
        return if (wounded) base * NpcStateThresholds.WOUNDED_FLEE_MULTIPLIER else base
    }

    override fun propose(ctx: NpcContext): NpcGoal? = proposeInternal(ctx)

    private fun proposeInternal(ctx: NpcContext): NpcGoal? {
        val threat = threatOf(ctx) ?: return null
        val ship = ctx.self.ship
        val currentGoal = ctx.self.state.goal

        // TD-81 (Фикс Landing Bug): если уже в FleeFrom с целью — проверяем прибытие
        if (currentGoal is NpcGoal.FleeFrom) {
            val targetObjectId = currentGoal.targetObjectId
            if (targetObjectId != null) {
                when (currentGoal.targetKind) {
                    org.oncraft.world.model.FleeTargetKind.JUMP -> {
                        // Прибыли к jump point → уходим через JumpTo
                        val jp = ctx.system.jumpPoints.find { it.id == targetObjectId }
                        if (jp != null) {
                            val dist = NpcAiMath.distance(
                                ship.positionFloat.first, ship.positionFloat.second,
                                jp.coordinates.x.toFloat(), jp.coordinates.y.toFloat()
                            )
                            if (dist < JUMP_PREFER_RADIUS) {
                                return NpcGoal.JumpTo(
                                    targetSystemId = jp.targetSystemId,
                                    jumpPointId = jp.id
                                )
                            }
                        }
                        return currentGoal
                    }
                    org.oncraft.world.model.FleeTargetKind.HANGAR -> {
                        val distToTarget = distanceToObject(ship, targetObjectId, ctx)
                        if (distToTarget != null && distToTarget < NpcAiMath.LANDING_ZONE_RADIUS) {
                            // Прибыли к СВОЕЙ цели — садимся
                            if (DEBUG_LANDING_ZONE) {
                                val role = ctx.self.role
                                println("[t=${ctx.tick}] LANDING TRIGGER (FLEE): ${ship.shipId.take(8)} role=$role " +
                                    "obj=$targetObjectId dist=${distToTarget.toInt()} pos=(${ship.positionFloat})")
                            }
                            return NpcGoal.DockAt(targetObjectId, reason = DockReason.FLEE)
                        }
                        // Ещё не прибыли — продолжаем flee
                        return currentGoal
                    }
                }
            }
            // Fallback: FleeFrom без цели, но уже у ангара → DockAt
            val nearHangar = nearestHangarId(ctx)
            if (nearHangar != null) {
                val distToHangar = distanceToObject(ship, nearHangar, ctx)
                if (distToHangar != null && distToHangar < NpcAiMath.LANDING_ZONE_RADIUS) {
                    return NpcGoal.DockAt(nearHangar, reason = DockReason.FLEE)
                }
            }
        }

        // TD-81 (Фикс Landing Bug): новый flee — выбираем цель ОДИН РАЗ
        // Приоритет 1: jump point (ближе 800)
        val jump = nearestJumpPoint(ctx)
        if (jump != null) {
            // Уже у jump point → сразу JumpTo
            val distToJump = NpcAiMath.distance(
                ship.positionFloat.first, ship.positionFloat.second,
                jump.coordinates.x.toFloat(), jump.coordinates.y.toFloat()
            )
            if (distToJump < JUMP_PREFER_RADIUS) {
                return NpcGoal.JumpTo(
                    targetSystemId = jump.targetSystemId,
                    jumpPointId = jump.id
                )
            }
            return NpcGoal.FleeFrom(
                shipId = threat,
                targetObjectId = jump.id,
                targetKind = org.oncraft.world.model.FleeTargetKind.JUMP
            )
        }

        // Приоритет 2: ангар (станция/медленная планета)
        val nearestHangar = nearestHangarId(ctx)
        if (nearestHangar != null) {
            // Уже у ангара → сразу DockAt
            val distToHangar = distanceToObject(ship, nearestHangar, ctx)
            if (distToHangar != null && distToHangar < NpcAiMath.LANDING_ZONE_RADIUS) {
                return NpcGoal.DockAt(nearestHangar, reason = DockReason.FLEE)
            }
            return NpcGoal.FleeFrom(
                shipId = threat,
                targetObjectId = nearestHangar,
                targetKind = org.oncraft.world.model.FleeTargetKind.HANGAR
            )
        }

        // Fallback: flee без цели (старое поведение — противоположное от угрозы)
        return NpcGoal.FleeFrom(shipId = threat, targetObjectId = null, targetKind = org.oncraft.world.model.FleeTargetKind.HANGAR)
    }

    /** Ближайший jump point, если он ближе JUMP_PREFER_RADIUS (Фикс 1). */
    private fun nearestJumpPoint(ctx: NpcContext): org.oncraft.space.model.JumpPoint? {
        val ship = ctx.self.ship
        return ctx.system.jumpPoints
            .mapNotNull { jp ->
                val d = NpcAiMath.distance(
                    ship.positionFloat.first, ship.positionFloat.second,
                    jp.coordinates.x.toFloat(), jp.coordinates.y.toFloat()
                )
                if (d <= JUMP_PREFER_RADIUS) jp to d else null
            }
            .minByOrNull { (_, d) -> d }
            ?.first
    }

    override fun canOwn(goal: NpcGoal): Boolean = goal is NpcGoal.FleeFrom

    private fun logReputationDiagnostic(ctx: NpcContext, threatId: String?) {
        if (!ReputationDebugLog.enabled()) return
        val opinion = effectiveOpinion(ctx, threatId)
        ReputationDebugLog.log(
            "[ReputationDebug] flee id=${ctx.self.ship.shipId} threat=${threatId ?: "none"} " +
                "effectiveOpinion=$opinion HOSTILE_THRESHOLD=${NpcAiMath.HOSTILE_THRESHOLD} would_flee=${threatId != null}",
            tick = ctx.tick
        )
    }

    private fun effectiveOpinion(ctx: NpcContext, threatId: String?): Int =
        ((ctx.reputation.factionReputation.values.firstOrNull() ?: 0) * 0.6 +
            (threatId?.let { ctx.reputation.personalReputation[it] } ?: 0) * 0.4).toInt()

    private fun threatOf(ctx: NpcContext): String? {
        val ship = ctx.self.ship
        val radius = if (ctx.fleeing) THREAT_RADIUS * THREAT_EXIT_FACTOR else THREAT_RADIUS
        return ctx.nearby
            .asSequence()
            .filter { it.shipId != ship.shipId }
            .filter { roleOf(it, ctx) == NpcRole.PIRATE }
            // Пират не боится пирата: угроза — только чужая фракция.
            // Без этого фильтра пират в стае видел в соседе «враждебного
            // пирата» (в логе — `pirate_gunship` и `raider_mk2` бегут друг
            // от друга) и вся стая разбегалась.
            .filter { other -> other.faction != ship.faction }
            .filter { other ->
                // TD-80/3e: raidTendency удалён — используем только FactionRegistry.isHostile.
                ctx.hostile(ship.faction, other.faction)
            }
            .filter { distanceBetween(ship, it) < radius }
            .minByOrNull { distanceBetween(ship, it) }
            ?.shipId
    }

    /** Diagnostic: log why freighter is not fleeing. */
    private fun diagnoseThreat(ctx: NpcContext, shipId: String) {
        if (ctx.self.ship.shipId != shipId) return
        val ship = ctx.self.ship
        val pirates = ctx.nearby.filter { it.shipId != ship.shipId && roleOf(it, ctx) == NpcRole.PIRATE }
        if (pirates.isNotEmpty()) {
            val hostileCount = pirates.count { ctx.hostile(ship.faction, it.faction) }
            val nearCount = pirates.count { distanceBetween(ship, it) < THREAT_RADIUS }
            val hostileNear = pirates.filter { ctx.hostile(ship.faction, it.faction) && distanceBetween(ship, it) < THREAT_RADIUS }
            println("[FLEE-DEBUG] ${ship.shipId} piratesNear=${pirates.size} hostile=$hostileCount nearRadius=$nearCount hostileNear=${hostileNear.size}")
            hostileNear.forEach {
                val d = distanceBetween(ship, it)
                println("[FLEE-DEBUG]   threat=${it.shipId} faction=${it.faction} dist=${d.toInt()} hostile=${ctx.hostile(ship.faction, it.faction)}")
            }
        } else {
            println("[FLEE-DEBUG] ${ship.shipId} noPiratesNearby")
        }
    }

    private fun nearestHangarId(ctx: NpcContext): String? {
        // TD-81 (Фикс 2): приоритет целей побега — БЕЗ лун.
        //  1) станция (статична);
        //  2) медленная планета (periodTicks > SLOW_PLANET_PERIOD);
        // Луны (periodTicks <= SLOW_PLANET_PERIOD) — никогда: автопилот не догоняет.
        val candidates = ctx.system.hangarObjectIds().filter { id ->
            val period = ctx.system.periodOf(id)
            when {
                ctx.system.findStation(id) != null -> true               // станция
                ctx.system.findPlanet(id) != null ->
                    period == null || period > SLOW_PLANET_PERIOD           // планета (без орбиты или медленная)
                else -> false                                               // луна → никогда
            }
        }
        return candidates
            .mapNotNull { id ->
                val pos = ctx.system.positionOf(id, ctx.tick) ?: return@mapNotNull null
                id to distanceToPoint(ctx.self.ship, pos.x.toFloat(), pos.y.toFloat())
            }
            .minByOrNull { (_, d) -> d }
            ?.first
    }

    private fun roleOf(ship: org.oncraft.system.state.ShipInSpace, ctx: NpcContext): NpcRole =
        ctx.roleOf(ship.shipId) ?: NpcRole.fromControllerType(ship.controller)

    private fun distanceToObject(
        ship: org.oncraft.system.state.ShipInSpace,
        objectId: String,
        ctx: NpcContext
    ): Double? {
        val pos = ctx.system.positionOf(objectId, ctx.tick) ?: return null
        return distanceToPoint(ship, pos.x.toFloat(), pos.y.toFloat())
    }

    private fun distanceBetween(a: org.oncraft.system.state.ShipInSpace, b: org.oncraft.system.state.ShipInSpace): Double =
        distanceToPoint(a, b.positionFloat.first, b.positionFloat.second)

    private fun distanceToPoint(ship: org.oncraft.system.state.ShipInSpace, x: Float, y: Float): Double {
        val dx = (x - ship.positionFloat.first).toDouble()
        val dy = (y - ship.positionFloat.second).toDouble()
        return sqrt(dx * dx + dy * dy)
    }
}
