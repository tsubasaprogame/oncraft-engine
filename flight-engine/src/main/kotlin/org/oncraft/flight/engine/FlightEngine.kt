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
 * - turn: доля от maxTurnRate (используем PI/8 за тик)
 */
class FlightEngine(
    private val maxTurnRatePerTick: Double = PI / 8,
    private val maxSpeed: Double = 1.0,
    private val maxAccel: Double = 0.8,
    private val autopilotTurnMultiplier: Double = 2.0
) {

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
        val acceleration = command.thrust * maxAccel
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
        val target = ship.targetCoordinates ?: return ship
        val dx = (target.x - ship.coordinates.x).toDouble()
        val dy = (target.y - ship.coordinates.y).toDouble()
        val dist = kotlin.math.sqrt(dx * dx + dy * dy)

        // Зона 1: СТОП (<= 5 units), только если нет tracking цели
        if (dist <= 5.0 && ship.targetObjectId == null) {
            return ship.copy(
                velocity = Velocity.ZERO,
                targetCoordinates = null
            )
        }

        val ux = dx / dist
        val uy = dy / dist
        // perp = поворот (ux, uy) на 90°
        val px = -uy
        val py = ux

        // Поворот к цели
        val targetHeading = atan2(dy, dx)
        val rawTurn = normalizeAngle(targetHeading - ship.heading)
        val maxTurn = maxTurnRatePerTick * autopilotTurnMultiplier
        val newHeading = ship.heading + rawTurn.coerceIn(-maxTurn, maxTurn)

        // Разложить скорость на продольную/поперечную
        val vAlong = ship.velocity.vx * ux + ship.velocity.vy * uy
        val vPerp = ship.velocity.vx * px + ship.velocity.vy * py

        // Безопасная скорость для торможения до цели
        // Дискретное торможение: не быстрее чем тормозной путь
        // и не больше оставшейся дистанции (иначе перелетим за tick)
        val effectiveDist = (dist - 5.0).coerceAtLeast(0.0)
        val safeSpeed = kotlin.math.min(
            kotlin.math.sqrt(2.0 * maxAccel * effectiveDist),
            effectiveDist
        ).coerceAtMost(maxSpeed)

        // Продольная: тянем к safeSpeed шагом до maxAccel
        val newVAlong = when {
            vAlong < safeSpeed -> (vAlong + maxAccel).coerceAtMost(safeSpeed)
            vAlong > safeSpeed -> (vAlong - maxAccel).coerceAtLeast(safeSpeed)
            else -> vAlong
        }

        // Поперечная: гасим за maxAccel * 0.7, чтобы не сносило
        val perpDamp = maxAccel * 0.7
        val newVPerp = when {
            vPerp > perpDamp -> vPerp - perpDamp
            vPerp < -perpDamp -> vPerp + perpDamp
            else -> 0.0
        }

        val newVx = ux * newVAlong + px * newVPerp
        val newVy = uy * newVAlong + py * newVPerp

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
        val clamped = GridNavigator.clamp(Coordinates(newX, newY), map.width, map.height)

        return ship.copy(
            coordinates = clamped,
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
