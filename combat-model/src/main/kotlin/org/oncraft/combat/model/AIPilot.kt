package org.oncraft.combat.model

import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.GridNavigator
import org.oncraft.space.model.JumpPoint
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import kotlin.math.sqrt

/**
 * TD-20.5 MVP: заполняет боевой план AI-корабля.
 *
 * Поведение зависит от aggression:
 *   - aggression < 0.3  — EVADE (убегает от ближайшего врага или идёт к jump point).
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
        height: Int = 1000,
        lastAttackers: Map<String, String> = emptyMap(),
        jumpPoints: List<JumpPoint> = emptyList()
    ): CombatPlan? {
        val self = state.findShip(shipId) ?: return null
        if (!self.isAlive) return null

        val enemies = state.ships.values.filter { other ->
            other.shipId != shipId &&
                other.isAlive &&
                isHostile(self.faction, other.faction)
        }
        if (enemies.isEmpty()) return null

        // Пассивный профиль — уходим к jump point или убегаем от ближайшего врага.
        if (profile.aggression < EVADE_THRESHOLD) {
            // Если есть jump point — уходим туда (мечта выжить).
            val jp = jumpPoints.minByOrNull { distanceSq(self.positionFloat, Pair(it.coordinates.x.toFloat(), it.coordinates.y.toFloat())) }
            if (jp != null) {
                val wp = Coordinates(jp.coordinates.x, jp.coordinates.y)
                return CombatPlan(playerId = shipId, waypoints = listOf(wp))
            }
            // Fallback: бежим от ближайшего врага.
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
            // Если есть jump point — уходим туда.
            val jp = jumpPoints.minByOrNull { distanceSq(self.positionFloat, Pair(it.coordinates.x.toFloat(), it.coordinates.y.toFloat())) }
            if (jp != null) {
                val wp = Coordinates(jp.coordinates.x, jp.coordinates.y)
                return CombatPlan(playerId = shipId, waypoints = listOf(wp))
            }
            val threat = enemies.minByOrNull { distanceSq(self.positionFloat, it.positionFloat) }
                ?: return null
            val escape = pointAwayFrom(self.positionFloat, threat.positionFloat, 100f, width, height)
            return CombatPlan(playerId = shipId, waypoints = listOf(escape))
        }

        // Бой.
        // TD-20.8d: retaliation — если по мне попали, бью в ответ.
        val retaliateTargetId = lastAttackers[shipId]
        val target = if (retaliateTargetId != null) {
            enemies.firstOrNull { it.shipId == retaliateTargetId }
                ?: selectTarget(self, enemies, profile.targetStrategy, weaponResolver)
        } else {
            selectTarget(self, enemies, profile.targetStrategy, weaponResolver)
        }
        val weapons = weaponResolver.weaponsFor(self.ship)
        val maxRange = weapons.maxOfOrNull { it.range } ?: 0

        // Реальная дистанция — для проверки стрельбы.
        val realDist = distance(self.positionFloat, target.positionFloat)

        // Предсказанная — для движения (наперерез).
        val predictedTarget = predictPosition(self, target, realDist, maxRange)
        val moveDist = distance(self.positionFloat, predictedTarget)

        // Стреляем если РЕАЛЬНО близко (по текущей позиции цели).
        return if (maxRange > 0 && realDist <= maxRange.toFloat()) {
            CombatPlan(playerId = shipId, target = target.shipId)
        } else {
            val approach = if (maxRange > 0) maxRange.toFloat() * 0.8f else 5f
            val step = (moveDist - approach).coerceAtLeast(1f)
            val wp = pointToward(self.positionFloat, predictedTarget, step, width, height)
            CombatPlan(playerId = shipId, waypoints = listOf(wp), target = target.shipId)
        }
    }

    /**
     * Выбор цели по стратегии профиля.
     *
     * ## Два исправленных дефекта
     *
     * **`HIGHEST_DPS` был дублем `WEAKEST`:** обе ветки делали
     * `minByOrNull { hullHp }`. Профили `corsair_calculated` и
     * `federation_elite` задумывались как «бьёт самого опасного»,
     * а на деле добивали самого слабого. Теперь считается суммарный
     * урон оружия цели — это и есть «высокий DPS».
     *
     * **`RANDOM` использовал `enemies.random()`** — не seeded, то есть
     * реплей и кооп расходились. Заменено на детерминированный выбор
     * по `shipId`.
     */
    private fun selectTarget(
        self: ShipInSpace,
        enemies: List<ShipInSpace>,
        strategy: TargetStrategy,
        weaponResolver: WeaponResolver,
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
            // Детерминированная «случайность»: без Random, иначе реплей
            // и кооп выбирают разные цели при одинаковом состоянии.
            TargetStrategy.RANDOM -> enemies.minByOrNull {
                kotlin.math.abs((self.shipId + it.shipId).hashCode())
            } ?: enemies.first()
            TargetStrategy.HIGHEST_DPS -> enemies.maxByOrNull { enemy ->
                val weapons = runCatching { weaponResolver.weaponsFor(enemy.ship) }
                    .getOrDefault(emptyList())
                weapons.sumOf { it.damage }
            } ?: enemies.first()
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

    /**
     * TD-20.8c: предсказать позицию цели с упреждением.
     *
     * Итеративно: за сколько тиков мы догоним цель? На каждом шаге
     * цель двигается по своему velocity, мы — по направлению к ней.
     * 3 итерации достаточно для сходимости.
     *
     * Если у цели нет velocity — вернуть текущую позицию.
     */
    private fun predictPosition(
        self: ShipInSpace,
        target: ShipInSpace,
        initialDist: Float,
        maxRange: Int
    ): Pair<Float, Float> {
        val tv = target.velocity
        val sv = self.velocity
        val targetSpeed = sqrt((tv.vx * tv.vx + tv.vy * tv.vy).toDouble()).toFloat()
        val selfSpeed = sqrt((sv.vx * sv.vx + sv.vy * sv.vy).toDouble()).toFloat()

        // Если цели неподвижны или скорости нет — ничего не предсказываем.
        if (targetSpeed < 0.01f && selfSpeed < 0.01f) {
            return target.positionFloat
        }

        val ourSpeed = selfSpeed.coerceAtLeast(0.5f)
        var px = target.positionFloat.first
        var py = target.positionFloat.second

        repeat(3) {
            val dx = px - self.positionFloat.first
            val dy = py - self.positionFloat.second
            val d = sqrt((dx * dx + dy * dy).toDouble()).toFloat().coerceAtLeast(0.001f)
            val t = d / ourSpeed
            px = (target.positionFloat.first + tv.vx * t).toFloat()
            py = (target.positionFloat.second + tv.vy * t).toFloat()
        }
        return Pair(px, py)
    }
}
