package org.oncraft.flight.engine

import org.oncraft.entity.model.Coordinates
import org.oncraft.grid.model.GridNavigator
import org.oncraft.grid.model.SystemMap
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
 * - thrust: доля от maxThrust корабля
 * - turn: доля от maxTurnRate (используем PI/8 за тик)
 */
class FlightEngine(
    private val maxTurnRatePerTick: Double = PI / 8
) {

    /**
     * Обновить состояние системы за один тик.
     *
     * Для каждого корабля:
     * 1. Применить velocity к координатам
     * 2. Клэмпнуть по границам
     */
    fun tick(state: SystemState, map: SystemMap): SystemState {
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
        map: SystemMap
    ): ShipInSpace {
        val newHeading = ship.heading + command.turn * maxTurnRatePerTick
        val acceleration = command.thrust * maxThrust(ship)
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
        map: SystemMap
    ): ShipInSpace {
        val target = ship.targetCoordinates ?: return ship
        val dist = GridNavigator.distance(ship.coordinates, target)

        // Зона 1: СТОП (< 5 units)
        if (dist < 5.0) {
            return ship.copy(
                velocity = Velocity.ZERO,
                targetCoordinates = null
            )
        }

        // Поворот к цели
        val (dx, dy) = GridNavigator.direction(ship.coordinates, target)
        val targetHeading = atan2(dy, dx)
        val turn = normalizeTurn(targetHeading - ship.heading)

        // Вычисляем max velocity на основе дистанции (v_max = sqrt(2*dist))
        // Это гарантирует что корабль может затормозить в пределах dist
        val maxVelocity = kotlin.math.sqrt(2.0 * dist)

        val currentSpeed = kotlin.math.sqrt(
            ship.velocity.vx * ship.velocity.vx +
            ship.velocity.vy * ship.velocity.vy
        )

        // Зона 2: ТОРМОЖЕНИЕ (< 50 units)
        if (dist < 50.0) {
            // Если скорость выше max — гасим, иначе — лёгкий thrust к цели
            if (currentSpeed > maxVelocity) {
                val factor = 0.5
                val newVx = ship.velocity.vx * factor
                val newVy = ship.velocity.vy * factor
                return ship.copy(
                    velocity = Velocity(newVx, newVy),
                    heading = targetHeading
                )
            } else {
                val command = ShipCommand(thrust = 0.3, turn = turn)
                return applyCommand(ship.copy(heading = targetHeading), command, map)
            }
        }

        // Зона 3: ПОДХОД (< 150 units)
        if (dist < 150.0) {
            if (currentSpeed > maxVelocity) {
                // Торможение — гасим velocity
                val factor = 0.7
                val newVx = ship.velocity.vx * factor
                val newVy = ship.velocity.vy * factor
                return ship.copy(
                    velocity = Velocity(newVx, newVy),
                    heading = targetHeading
                )
            } else {
                // Разгон до maxVelocity
                val command = ShipCommand(thrust = 0.7, turn = turn)
                return applyCommand(ship.copy(heading = targetHeading), command, map)
            }
        }

        // Зона 4: ДАЛЕКО — полный вперёд (без превышения maxVelocity)
        if (currentSpeed < maxVelocity) {
            val command = ShipCommand(thrust = 1.0, turn = turn)
            return applyCommand(ship, command, map)
        } else {
            // Превышен safe speed — лёгкое торможение
            val factor = 0.9
            val newVx = ship.velocity.vx * factor
            val newVy = ship.velocity.vy * factor
            return ship.copy(
                velocity = Velocity(newVx, newVy),
                heading = targetHeading
            )
        }
    }

    // ---- private helpers ----

    private fun updatePosition(ship: ShipInSpace, map: SystemMap): ShipInSpace {
        if (ship.velocity.isStationary()) return ship
        val newX = ship.coordinates.x + ship.velocity.vx.toInt()
        val newY = ship.coordinates.y + ship.velocity.vy.toInt()
        val clamped = GridNavigator.clamp(Coordinates(newX, newY), map.width, map.height)
        return ship.withPosition(clamped)
    }

    private fun maxThrust(ship: ShipInSpace): Double {
        return 1.0
    }

    private fun normalizeTurn(angle: Double): Double {
        var a = angle
        while (a > PI) a -= 2 * PI
        while (a < -PI) a += 2 * PI
        return (a / maxTurnRatePerTick).coerceIn(-1.0, 1.0)
    }
}
