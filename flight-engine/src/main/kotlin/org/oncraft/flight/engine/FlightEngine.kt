package org.oncraft.flight.engine

import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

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
        val base = maxAccel * (s.toDouble() / 5.0)
        // TD-22-engine-feel: accel-стат даёт +10% за единицу.
        // mk1 (+1) → 1.1x, mk3 (+4) → 1.4x поверх базовой скорости.
        val accelBonus = 1.0 + (ship.ship.accel.coerceAtLeast(0) / 10.0)
        val massFactor = ship.ship.massFactor.toDouble().coerceIn(0.05, 1.0)
        return base * accelBonus * massFactor
    }

    /**
     * TD-22-engine-feel: turn-стат увеличивает максимальный поворот.
     * +5% за единицу. mk1 (+1) → 1.05x, mk3 (+3) → 1.15x.
     */
    private fun effectiveMaxTurnRate(ship: ShipInSpace): Double {
        val turnBonus = 1.0 + (ship.ship.turn.coerceAtLeast(0) / 20.0)
        val massFactor = ship.ship.massFactor.toDouble().coerceIn(0.05, 1.0)
        return maxTurnRatePerTick * turnBonus * massFactor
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
        val newHeading = ship.heading + command.turn * effectiveMaxTurnRate(ship)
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
     * TD-82 v3: поворот + гашение боковой скорости.
     *
     * Три фазы каждый tick:
     *  1. Heading плавно поворачивается к цели (dynamic maxTurnRate) — даёт ВИДИМЫЕ развороты.
     *  2. Velocity "тянется" к направлению heading (sideGrip=0.9) — гасит боковой снос.
     *  3. Тяга вдоль heading по safeSpeed — управляет скоростью сближения.
     *
     * sideGrip: 0.0 = нет гашения (старое поведение, орбиты),
     *           1.0 = мгновенное выравнивание.
     *           0.9 = почти мгновенное гашение боковой составляющей.
     *
     * turnBoost: динамический множитель maxTurnRate по дистанции.
     *           1.0 = далеко (плавный полёт), до 16.0 = у цели (мгновенный разворот).
     */
    private val sideGrip: Double = 0.9

    /**
     * Автопилот: один шаг к цели.
     */
    fun autopilotTick(
        ship: ShipInSpace,
        map: StarSystem
    ): ShipInSpace {
        val shipF = ship.positionFloat
        val targetFloatX = ship.targetFloatX ?: ship.targetCoordinates?.x?.toFloat()
        val targetFloatY = ship.targetFloatY ?: ship.targetCoordinates?.y?.toFloat()
        if (targetFloatX == null || targetFloatY == null) return ship

        val dx = (targetFloatX - shipF.first).toDouble()
        val dy = (targetFloatY - shipF.second).toDouble()
        val dist = kotlin.math.sqrt(dx * dx + dy * dy)

        // Deadzone: остановка у цели.
        if (dist <= 2.0) {
            return ship.copy(
                velocity = Velocity.ZERO,
                targetCoordinates = null,
                targetObjectId = null,
                targetFloatX = null,
                targetFloatY = null
            )
        }

        val maxSpd = effectiveMaxSpeed(ship)
        val accel = effectiveMaxAccel(ship)
        if (accel <= 0.0) return ship

        // === 1. HEADING: плавный поворот к цели ===
        val targetHeading = atan2(dy, dx)
        val rawTurn = normalizeAngle(targetHeading - ship.heading)
        // TD-82 v3: динамический turn rate — плавный вдали, быстрый вблизи.
        // Без этого постоянный PI/48 даёт физическую орбиту R = v/ω.
        // Приближаясь к цели — резко повышаем turn rate.
        val baseTurn = effectiveMaxTurnRate(ship) * autopilotTurnMultiplier
        val turnBoost = when {
            dist < 5.0  -> 16.0
            dist < 20.0 -> 6.0
            dist < 60.0 -> 3.0
            else        -> 1.0
        }
        val maxTurn = baseTurn * turnBoost
        val newHeading = ship.heading + rawTurn.coerceIn(-maxTurn, maxTurn)
        val cosH = cos(newHeading)
        val sinH = sin(newHeading)

        // === 2. SIDE GRIP: гасим боковую составляющую velocity ===
        // Проекция velocity на "вперёд" (heading) и "вбок" (перпендикуляр).
        val vAlong = ship.velocity.vx * cosH + ship.velocity.vy * sinH
        val perpX = -sinH   // перпендикуляр к heading
        val perpY = cosH
        val vSide = ship.velocity.vx * perpX + ship.velocity.vy * perpY

        // Боковую компоненту уменьшаем, продольную оставляем.
        val newVSide = vSide * (1.0 - sideGrip)
        val vxAfterGrip = vAlong * cosH + newVSide * perpX
        val vyAfterGrip = vAlong * sinH + newVSide * perpY

        // === 3. THRUST вдоль heading по safeSpeed ===
        val safeSpeed = kotlin.math.sqrt(2.0 * maxDecel * dist)
            .coerceAtMost(maxSpd)

        val thrust = ((safeSpeed - vAlong) / accel).coerceIn(-1.0, 1.0)

        var newVx = vxAfterGrip + thrust * accel * cosH
        var newVy = vyAfterGrip + thrust * accel * sinH

        // Клэмп модуля.
        val newSpd = kotlin.math.sqrt(newVx * newVx + newVy * newVy)
        if (newSpd > maxSpd && newSpd > 0.0) {
            val k = maxSpd / newSpd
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
