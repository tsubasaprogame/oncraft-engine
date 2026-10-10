package org.oncraft.flight.engine

import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.GridNavigator
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import java.util.Locale

/**
 * Движок полёта в системе.
 *
 * Только физика движения. БЕЗ AI, БЕЗ боя.
 *
 * Единицы:
 * - координаты: units
 * - скорость: units per tick
 * - время: ticks
 * - thrust: доля от maxAccel (1.0 = максимальное ускорение)
 * - turn: доля от maxTurnRate (используем PI/16 за тик)
 */
class FlightEngine(
    // TD-79b phase 1: уменьшенный turn rate (было PI/16) — плавные повороты.
    private val maxTurnRatePerTick: Double = PI / 48,
    private val maxSpeed: Double = 1.0,
    private val maxAccel: Double = 0.8,
    private val autopilotTurnMultiplier: Double = 1.0
) {

    private val maxDecel = 2.0   // тормозит в 2.5x охотнее, чем ускоряется

    /** TD-79b phase 2.1: радиус, в котором работает arrival mode. */
    private val arrivalRadius = 30.0

    /** TD-79b phase 2.1: тормозим сильнее при выравнивании прямо на цель. */
    private val arrivalDecelMultiplier = 2.5

    companion object {
        /** TD-79b phase 2.1: максимальный угол до цели для прямого торможения (~20°). */
        const val ARRIVAL_MAX_ANGLE: Double = PI / 9
    }

    /**
     * TD-20.8: скорость корабля масштабируется от ShipInstance.speed.
     * Базовая скорость 5 = maxSpeed как есть. speed 10 = 2x, speed 4 = 0.8x.
     */
    private fun effectiveMaxSpeed(ship: ShipInSpace): Double {
        val s = ship.ship.speed.coerceAtLeast(1)
        return maxSpeed * (s.toDouble() / 5.0)
    }

    private fun effectiveMaxAccel(ship: ShipInSpace): Double {
        val s = ship.ship.speed.coerceAtLeast(1)
        return maxAccel * (s.toDouble() / 5.0)
    }

    /**
     * Обновить состояние системы за один тик.
     *
     * Для каждого корабля:
     * 1. Применить velocity к координатам
     * 2. Клэмпнуть по границам
     */
    fun tick(state: SystemState, map: StarSystem): SystemState {
        val newShips = state.ships.mapValues { (_, ship) ->
            updatePosition(ship, map)
        }
        return state.copy(ships = newShips).advanceTick()
    }

    /**
     * Применить команду управления к кораблю.
     * Возвращает нового ShipInSpace (immutable).
     */
    fun applyCommand(
        ship: ShipInSpace,
        command: ShipCommand,
        map: StarSystem
    ): ShipInSpace {
        val newHeading = ship.heading + command.turn * maxTurnRatePerTick
        val acceleration = command.thrust * effectiveMaxAccel(ship)
        val newVx = ship.velocity.vx + acceleration * cos(newHeading)
        val newVy = ship.velocity.vy + acceleration * sin(newHeading)

        return ship.copy(
            heading = newHeading,
            velocity = Velocity(newVx, newVy)
        )
    }

    /**
     * Автопилот: задать target для корабля.
     */
    fun setAutopilotTarget(
        ship: ShipInSpace,
        target: Coordinates
    ): ShipInSpace = ship.withTarget(target)

    /**
     * Один шаг автопилота к цели.
     */
    fun autopilotTick(
        ship: ShipInSpace,
        map: StarSystem
    ): ShipInSpace {
        // Точные Float-координаты корабля (coordinates + fractionalAccum).
        val shipF = ship.positionFloat
        // Цель: приоритет Float (если есть), fallback на Int targetCoordinates.
        val targetFloatX = ship.targetFloatX ?: ship.targetCoordinates?.x?.toFloat()
        val targetFloatY = ship.targetFloatY ?: ship.targetCoordinates?.y?.toFloat()
        if (targetFloatX == null || targetFloatY == null) return ship

        val dx = (targetFloatX - shipF.first).toDouble()
        val dy = (targetFloatY - shipF.second).toDouble()
        val dist = kotlin.math.sqrt(dx * dx + dy * dy)

        // TD-79b phase 2.1 (arrival mode): вблизи цели, если heading уже смотрит на цель
        // (малый угол), тормозим ПРЯМО по лучу — сильнее, без дуги.
        val targetHeading = atan2(dy, dx)
        val angleToTarget = kotlin.math.abs(normalizeAngle(targetHeading - ship.heading))
        val aligned = angleToTarget < ARRIVAL_MAX_ANGLE
        val approachDecel = if (dist < arrivalRadius && aligned) {
            maxDecel * arrivalDecelMultiplier
        } else {
            maxDecel
        }

        // Формула тормозного пути: v² = 2·a·s → v = sqrt(2·a·s).
        // s = dist (без вычета stoppingDist) — плавнее, без скачка в 0.
        val safeSpeed = kotlin.math.sqrt(2.0 * approachDecel * dist)
            .coerceAtMost(effectiveMaxSpeed(ship))

        // Жёсткий deadzone: остановиться на dist <= 2.0, если скорость невелика,
        // ИЛИ при overshoot (velocity направлена от цели).
        val currentSpeed = ship.velocity.magnitude
        val vxDbg = ship.velocity.vx
        val vyDbg = ship.velocity.vy
        val toTargetX = (targetFloatX - shipF.first).toDouble()
        val toTargetY = (targetFloatY - shipF.second).toDouble()
        val dot = vxDbg * toTargetX + vyDbg * toTargetY
        // Overshoot = промах: корабль движется ПРОТИВ цели И уже рядом с ней.
        // Без проверки dist корабль не сможет развернуться на новую цель,
        // если его старая velocity направлена не туда (см. combat waypoint 2).
        val overshoot = dot < 0 && currentSpeed > 0.1 && dist <= 5.0

        if (overshoot || dist <= 2.0) {
            // TD-20.1 fix: не обнулять fractionalAccum — иначе корабль "снапится" к int-позиции.
            // Остаток sub-pixel сохраняется, чтобы рендер остался там же, где корабль визуально остановился.
            return ship.copy(
                velocity = Velocity.ZERO,
                targetCoordinates = null,
                targetObjectId = null,
                targetFloatX = null,
                targetFloatY = null
            )
        }

        // TD-79b phase 2: унифицированная интеграция — ускорение ВДОЛЬ текущего heading
        // (как в applyCommand для игрока), а не вдоль луча к цели.
        // Поэтому разворот на 180° занимает время: velocity не «телепортируется».
        val rawTurn = normalizeAngle(targetHeading - ship.heading)
        val maxTurn = maxTurnRatePerTick * autopilotTurnMultiplier
        val newHeading = ship.heading + rawTurn.coerceIn(-maxTurn, maxTurn)

        // Продольная скорость = проекция текущей velocity на НОВЫЙ heading.
        val cosH = cos(newHeading)
        val sinH = sin(newHeading)
        val vAlong = ship.velocity.vx * cosH + ship.velocity.vy * sinH

        // thrust регулируется safeSpeed (тормозной путь), в пределах [-1, 1].
        val accel = effectiveMaxAccel(ship)
        val thrust = if (accel > 0.0) {
            ((safeSpeed - vAlong) / accel).coerceIn(-1.0, 1.0)
        } else 0.0

        // dt = 1 тик. Ускорение вдоль текущего heading.
        var newVx = ship.velocity.vx + thrust * accel * cosH
        var newVy = ship.velocity.vy + thrust * accel * sinH

        // Клэмп модуля скорости на maxSpeed.
        val newSpeed = kotlin.math.sqrt(newVx * newVx + newVy * newVy)
        val maxSpd = effectiveMaxSpeed(ship)
        if (newSpeed > maxSpd && newSpeed > 0.0) {
            val k = maxSpd / newSpeed
            newVx *= k
            newVy *= k
        }

        return ship.copy(
            velocity = Velocity(newVx, newVy),
            heading = newHeading
        )
    }

    // ---- private helpers ----

    private fun updatePosition(ship: ShipInSpace, map: StarSystem): ShipInSpace {
        if (ship.velocity.isStationary() && ship.fractionalAccum.isStationary()) {
            return ship
        }
        val totalVx = ship.velocity.vx + ship.fractionalAccum.vx
        val totalVy = ship.velocity.vy + ship.fractionalAccum.vy
        val intDx = totalVx.toInt()
        val intDy = totalVy.toInt()
        val newFrac = Velocity(totalVx - intDx, totalVy - intDy)

        val newX = ship.coordinates.x + intDx
        val newY = ship.coordinates.y + intDy

        return ship.copy(
            coordinates = Coordinates(newX, newY),
            fractionalAccum = newFrac
        )
    }

    private fun normalizeAngle(angle: Double): Double {
        var a = angle
        while (a > PI) a -= 2 * PI
        while (a < -PI) a += 2 * PI
        return a
    }
}
