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

    const val THREAT_RADIUS: Double = 200.0
    const val THREAT_EXIT_FACTOR: Double = 1.5
    const val RAID_TENDENCY_THRESHOLD: Float = 0.5f
    const val LANDING_TRIGGER_MARGIN: Double = 10.0

    /** TD-81 (Фикс 1): приоритет jump point для побега, если он ближе этого радиуса. */
    const val JUMP_PREFER_RADIUS: Double = 800.0
    const val LANDING_TRIGGER_MIN: Double = 50.0

    override val type = ConsiderationType.FLEE

    override fun score(ctx: NpcContext): Float =
        if (threatOf(ctx) != null) 0.9f else 0f

    override fun propose(ctx: NpcContext): NpcGoal? = proposeInternal(ctx)

    private fun proposeInternal(ctx: NpcContext): NpcGoal? {
        val threat = threatOf(ctx) ?: return null
        val ship = ctx.self.ship

        val nearestHangar = nearestHangarId(ctx)
        if (nearestHangar != null) {
            val distToHangar = distanceToObject(ship, nearestHangar, ctx)
            val threshold = NpcAiMath.landingTriggerDist(ship)
            // TD-81 fix (Баг 1):
            //  1) distToHangar < threshold — стандартный случай (в пределах порога);
            //  2) targetCoordinates == null И dist < threshold*3 — автопилот прибыл
            //     к (возможно движущемуся) ангару и остановился в разумной близости.
            //  target==null И далеко = стартовое состояние свежего корабля — НЕ прибыл.
            //  // TODO: если этот эвристик сломается — явный waypointAssigned флаг (NpcGoal/NpcState).
            val arrived = distToHangar != null && (
                distToHangar < threshold ||
                    (ship.targetCoordinates == null && distToHangar < threshold * 3.0)
                )
            if (arrived) {
                return NpcGoal.DockAt(nearestHangar, reason = DockReason.TRADE)
            }
        }
        // TD-81 (Фикс 1): если рядом есть jump point — уходим в другую систему.
        // SystemSession автоматически переведёт в InTransit при достижении (dist <= radius).
        val jump = nearestJumpPoint(ctx)
        if (jump != null) {
            return NpcGoal.JumpTo(targetSystemId = jump.targetSystemId, jumpPointId = jump.id)
        }
        return NpcGoal.FleeFrom(threat)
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

    private fun threatOf(ctx: NpcContext): String? {
        val ship = ctx.self.ship
        val radius = if (ctx.fleeing) THREAT_RADIUS * THREAT_EXIT_FACTOR else THREAT_RADIUS
        return ctx.nearby
            .asSequence()
            .filter { it.shipId != ship.shipId }
            .filter { roleOf(it, ctx) == NpcRole.PIRATE }
            .filter { other ->
                val pirateState = ctx.stateOf(other.shipId)
                // TD-81 Step A: единый источник враждебности — FactionRegistry (data-driven).
                ctx.hostile(ship.faction, other.faction) &&
                    (pirateState == null || pirateState.raidTendency >= RAID_TENDENCY_THRESHOLD)
            }
            .filter { distanceBetween(ship, it) < radius }
            .minByOrNull { distanceBetween(ship, it) }
            ?.shipId
    }

    private fun nearestHangarId(ctx: NpcContext): String? =
        ctx.system.hangarObjectIds()
            .mapNotNull { id ->
                val pos = ctx.system.positionOf(id, ctx.tick) ?: return@mapNotNull null
                id to distanceToPoint(ctx.self.ship, pos.x.toFloat(), pos.y.toFloat())
            }
            .minByOrNull { (_, d) -> d }
            ?.first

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
