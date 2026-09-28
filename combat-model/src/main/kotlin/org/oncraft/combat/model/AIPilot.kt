package org.oncraft.combat.model

import org.oncraft.entity.model.Coordinates
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import kotlin.math.sqrt

/**
 * TD-20.5 MVP: заполняет боевой план AI-корабля.
 *
 * Stateless-объект. Вызывается из CombatSession.startResolution()
 * для каждого NPC-корабля в бою. Возвращает CombatPlan или null,
 * если действовать не нужно (нет врагов, корабль мёртв).
 */
object AIPilot {

    /**
     * Заполнить план для одного AI-корабля.
     *
     * @param state         текущее состояние системы
     * @param shipId        id AI-корабля, для которого строим план
     * @param profile       AI-профиль (агрессия, стратегия, retreat)
     * @param playerIds     id игроков (исключаются из списка врагов)
     * @param weaponResolver резолвер оружия из ShipInstance
     * @return CombatPlan или null
     */
    fun fillPlan(
        state: SystemState,
        shipId: String,
        profile: AiProfile,
        playerIds: Set<String>,
        weaponResolver: WeaponResolver
    ): CombatPlan? {
        val self = state.findShip(shipId) ?: return null
        if (!self.isAlive) return null

        // Враги = все живые корабли, кроме себя и кроме игроков.
        val enemies = state.ships.values.filter { other ->
            other.shipId != shipId &&
                other.isAlive &&
                other.shipId !in playerIds
        }
        if (enemies.isEmpty()) return null

        val target = selectTarget(self, enemies, profile)
        val dist = distance(self.positionFloat, target.positionFloat)

        // Проверка retreat: HP ниже порога и профиль не HOLD_POSITION.
        val hpFraction = self.ship.hullHp.toDouble() / self.ship.maxHullHp.coerceAtLeast(1)
        val wantsRetreat = hpFraction < profile.retreatHpThreshold &&
            profile.lowHpBehavior != LowHpBehavior.HOLD_POSITION

        if (wantsRetreat) {
            return retreatPlan(self, target)
        }

        // Бой: стоим и стреляем, если цель в радиусе. Иначе летим к ней.
        val weapons = weaponResolver.weaponsFor(self.ship)
        val maxRange = weapons.maxOfOrNull { it.range }?.toFloat() ?: 0f

        return if (maxRange > 0f && dist <= maxRange) {
            CombatPlan(playerId = shipId, target = target.shipId)
        } else {
            val approachDist = if (maxRange > 0f) {
                (maxRange * (1.0f - profile.distanceWeight.toFloat() * 0.5f))
                    .coerceAtLeast(1f)
            } else {
                0f // нет оружия — вплотную
            }
            val step = (dist - approachDist).coerceAtLeast(0f)
            val wp = pointToward(self, target, step)
            CombatPlan(
                playerId = shipId,
                waypoints = listOf(wp),
                target = target.shipId
            )
        }
    }

    private fun selectTarget(
        self: ShipInSpace,
        enemies: List<ShipInSpace>,
        profile: AiProfile
    ): ShipInSpace {
        return when (profile.targetStrategy) {
            TargetStrategy.WEAKEST -> enemies.minByOrNull { it.ship.hullHp } ?: enemies.first()
            TargetStrategy.STRONGEST -> enemies.maxByOrNull { it.ship.hullHp } ?: enemies.first()
            TargetStrategy.CLOSEST -> enemies.minByOrNull {
                distance(self.positionFloat, it.positionFloat)
            } ?: enemies.first()
            TargetStrategy.FARTHEST -> enemies.maxByOrNull {
                distance(self.positionFloat, it.positionFloat)
            } ?: enemies.first()
            TargetStrategy.RANDOM -> enemies.random()
            // MVP: HIGHEST_DPS → бьём слабого (нет данных об уроне врага без резолвера).
            TargetStrategy.HIGHEST_DPS -> enemies.minByOrNull { it.ship.hullHp } ?: enemies.first()
        }
    }

    /**
     * Retreat: waypoint в сторону ОТ угрозы на 100 единиц.
     * MVP: RETREAT, SURRENDER и LAND пока ведут себя одинаково.
     */
    private fun retreatPlan(self: ShipInSpace, threat: ShipInSpace): CombatPlan {
        val dx = self.positionFloat.first - threat.positionFloat.first
        val dy = self.positionFloat.second - threat.positionFloat.second
        val mag = sqrt((dx * dx + dy * dy).toDouble()).toFloat().coerceAtLeast(0.001f)
        val nx = dx / mag
        val ny = dy / mag
        val wp = Coordinates(
            (self.positionFloat.first + nx * 100f).toInt(),
            (self.positionFloat.second + ny * 100f).toInt()
        )
        return CombatPlan(playerId = self.shipId, waypoints = listOf(wp))
    }

    private fun distance(a: Pair<Float, Float>, b: Pair<Float, Float>): Float {
        val dx = a.first - b.first
        val dy = a.second - b.second
        return sqrt((dx * dx + dy * dy).toDouble()).toFloat()
    }

    private fun pointToward(
        self: ShipInSpace,
        target: ShipInSpace,
        distance: Float
    ): Coordinates {
        val selfPos = self.positionFloat
        val tgtPos = target.positionFloat
        val dx = tgtPos.first - selfPos.first
        val dy = tgtPos.second - selfPos.second
        val mag = sqrt((dx * dx + dy * dy).toDouble()).toFloat().coerceAtLeast(0.001f)
        val nx = dx / mag
        val ny = dy / mag
        return Coordinates(
            (selfPos.first + nx * distance).toInt(),
            (selfPos.second + ny * distance).toInt()
        )
    }
}