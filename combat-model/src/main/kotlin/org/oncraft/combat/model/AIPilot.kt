package org.oncraft.combat.model

import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.GridNavigator
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import kotlin.math.sqrt

/**
 * TD-20.5 MVP: заполняет боевой план AI-корабля.
 *
 * Поведение зависит от aggression:
 *   - aggression < 0.3  — EVADE (убегает от ближайшего врага).
 *   - aggression >= 0.3 — ENGAGE (выбирает цель, атакует, retreat при низком HP).
 *
 * Все waypoints клампятся к границам системы (width, height).
 */
object AIPilot {

    private const val EVADE_THRESHOLD = 0.3

    fun fillPlan(
        state: SystemState,
        shipId: String,
        profile: AiProfile,
        playerIds: Set<String>,
        weaponResolver: WeaponResolver,
        isHostile: (String?, String?) -> Boolean = { _, _ -> false },
        width: Int = 1000,
        height: Int = 1000
    ): CombatPlan? {
        val self = state.findShip(shipId) ?: return null
        if (!self.isAlive) return null

        val enemies = state.ships.values.filter { other ->
            other.shipId != shipId &&
                other.isAlive &&
                isHostile(self.faction, other.faction)
        }
        if (enemies.isEmpty()) return null

        // Пассивный профиль — убегаем от ближайшего врага.
        if (profile.aggression < EVADE_THRESHOLD) {
            val threat = enemies.minByOrNull { distanceSq(self.positionFloat, it.positionFloat) }
                ?: return null
            val escape = pointAwayFrom(self.positionFloat, threat.positionFloat, 100f, width, height)
            return CombatPlan(playerId = shipId, waypoints = listOf(escape))
        }

        // Retreat при низком HP (если профиль не HOLD_POSITION).
        val hpFrac = self.ship.hullHp.toDouble() / self.ship.maxHullHp.coerceAtLeast(1)
        if (hpFrac < profile.retreatHpThreshold &&
            profile.lowHpBehavior != LowHpBehavior.HOLD_POSITION
        ) {
            val threat = enemies.minByOrNull { distanceSq(self.positionFloat, it.positionFloat) }
                ?: return null
            val escape = pointAwayFrom(self.positionFloat, threat.positionFloat, 100f, width, height)
            return CombatPlan(playerId = shipId, waypoints = listOf(escape))
        }

        // Бой.
        val target = selectTarget(self, enemies, profile.targetStrategy)
        val weapons = weaponResolver.weaponsFor(self.ship)
        val maxRange = weapons.maxOfOrNull { it.range } ?: 0
        val dist = distance(self.positionFloat, target.positionFloat)

        return if (maxRange > 0 && dist <= maxRange.toFloat()) {
            CombatPlan(playerId = shipId, target = target.shipId)
        } else {
            val approach = if (maxRange > 0) maxRange.toFloat() * 0.8f else 5f
            val step = (dist - approach).coerceAtLeast(1f)
            val wp = pointToward(self.positionFloat, target.positionFloat, step, width, height)
            CombatPlan(playerId = shipId, waypoints = listOf(wp), target = target.shipId)
        }
    }

    private fun selectTarget(
        self: ShipInSpace,
        enemies: List<ShipInSpace>,
        strategy: TargetStrategy
    ): ShipInSpace {
        return when (strategy) {
            TargetStrategy.WEAKEST -> enemies.minByOrNull { it.ship.hullHp } ?: enemies.first()
            TargetStrategy.STRONGEST -> enemies.maxByOrNull { it.ship.hullHp } ?: enemies.first()
            TargetStrategy.CLOSEST -> enemies.minByOrNull {
                distanceSq(self.positionFloat, it.positionFloat)
            } ?: enemies.first()
            TargetStrategy.FARTHEST -> enemies.maxByOrNull {
                distanceSq(self.positionFloat, it.positionFloat)
            } ?: enemies.first()
            TargetStrategy.RANDOM -> enemies.random()
            TargetStrategy.HIGHEST_DPS -> enemies.minByOrNull { it.ship.hullHp } ?: enemies.first()
        }
    }

    private fun distanceSq(a: Pair<Float, Float>, b: Pair<Float, Float>): Float {
        val dx = a.first - b.first
        val dy = a.second - b.second
        return dx * dx + dy * dy
    }

    private fun distance(a: Pair<Float, Float>, b: Pair<Float, Float>): Float {
        return sqrt(distanceSq(a, b).toDouble()).toFloat()
    }

    /** Точка на distance от self в направлении ОТ врага, заклампенная к карте. */
    private fun pointAwayFrom(
        self: Pair<Float, Float>,
        threat: Pair<Float, Float>,
        distance: Float,
        width: Int,
        height: Int
    ): Coordinates {
        val dx = self.first - threat.first
        val dy = self.second - threat.second
        val mag = sqrt((dx * dx + dy * dy).toDouble()).toFloat().coerceAtLeast(0.001f)
        val nx = dx / mag
        val ny = dy / mag
        val raw = Coordinates(
            (self.first + nx * distance).toInt(),
            (self.second + ny * distance).toInt()
        )
        return GridNavigator.clamp(raw, width, height)
    }

    /** Точка на distance от self в направлении К цели, заклампенная к карте. */
    private fun pointToward(
        self: Pair<Float, Float>,
        target: Pair<Float, Float>,
        distance: Float,
        width: Int,
        height: Int
    ): Coordinates {
        val dx = target.first - self.first
        val dy = target.second - self.second
        val mag = sqrt((dx * dx + dy * dy).toDouble()).toFloat().coerceAtLeast(0.001f)
        val nx = dx / mag
        val ny = dy / mag
        val raw = Coordinates(
            (self.first + nx * distance).toInt(),
            (self.second + ny * distance).toInt()
        )
        return GridNavigator.clamp(raw, width, height)
    }
}
