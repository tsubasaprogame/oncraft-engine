package org.oncraft.app.system

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result as OnCraftResult
import org.oncraft.entity.model.Coordinates
import org.oncraft.flight.engine.FlightEngine
import org.oncraft.flight.engine.ShipCommand
import org.oncraft.space.model.GridNavigator
import org.oncraft.space.model.StarSystem
import org.oncraft.ship.model.ShipFactory
import org.oncraft.ship.model.ShipInstance
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import org.oncraft.tick.model.GameTime
import org.oncraft.tick.model.TimeScale
import org.oncraft.ui.cli.FlightSession

/**
 * Сессия полёта в системе.
 * Управляет SystemState + GameTime для одной системы.
 *
 * Пока для игрока одного. Позже — multiplayer.
 */
class SystemSession(
    override val map: StarSystem,
    val playerShipId: String,
    initialState: SystemState,
    var time: GameTime = GameTime()
) : FlightSession {

    override val gameTime: GameTime get() = time

    override var state: SystemState = initialState
        private set

    private val flightEngine = FlightEngine()

    override fun playerShip(): ShipInSpace? = state.findShip(playerShipId)

    /**
     * Применить команду управления к игроку.
     */
    override fun applyCommand(command: ShipCommand): OnCraftResult<SystemState> {
        val ship = playerShip()
            ?: return OnCraftResult.Failure(
                OnCraftError.EngineError("Player ship not found")
            )
        val updated = flightEngine.applyCommand(ship, command, map)
        state = state.withShip(updated)
        return OnCraftResult.Success(state)
    }

    /**
     * Установить цель автопилота.
     */
    override fun setAutopilotTarget(target: Coordinates): OnCraftResult<SystemState> {
        val ship = playerShip()
            ?: return OnCraftResult.Failure(
                OnCraftError.EngineError("Player ship not found")
            )
        state = state.withShip(ship.withTarget(target))
        return OnCraftResult.Success(state)
    }

    /**
     * Один tick. Автопилот для всех с targetCoordinates, потом tick().
     */
    override fun tick(n: Int): OnCraftResult<SystemState> {
        if (n <= 0) return OnCraftResult.Success(state)
        repeat(n) {
            // Пересчёт targetCoordinates для движущихся целей (с lead pursuit)
            val retargeted = state.ships.mapValues { (_, ship) ->
                val objectId = ship.targetObjectId ?: return@mapValues ship
                if (ship.targetCoordinates == null) {
                    return@mapValues ship.copy(targetObjectId = null)
                }
                val newCoords = leadPosition(ship, objectId)
                if (newCoords != null) ship.copy(targetCoordinates = newCoords)
                else ship.copy(targetCoordinates = null, targetObjectId = null)
            }
            state = state.copy(ships = retargeted)

            // Автопилот для всех кораблей с целью
            val updatedShips = state.ships.mapValues { (_, ship) ->
                if (ship.targetCoordinates != null) {
                    flightEngine.autopilotTick(ship, map)
                } else ship
            }
            state = state.copy(ships = updatedShips)

            // Общий tick (движение по velocity)
            state = flightEngine.tick(state, map)
            time = time.advance()
        }
        return OnCraftResult.Success(state)
    }

    override fun setTimeScale(scale: TimeScale) {
        time = time.withScale(scale)
    }

    override fun replaceState(newState: SystemState) {
        state = newState
    }

    private fun resolveTarget(targetId: String, tick: Long = state.tick): Coordinates? {
        map.findPlanet(targetId)?.let { return it.positionAt(tick) }
        // Find moon by searching through all planets
        map.planets.forEach { planet ->
            planet.findMoon(targetId)?.let { moon ->
                return planet.positionOfMoon(moon, tick)
            }
        }
        map.findStation(targetId)?.let { return it.positionAt(tick) }
        map.jumpPoints.find { it.targetSystemId == targetId || it.id == targetId }
            ?.let { return it.coordinates }
        return null
    }

    /**
     * Упреждение траектории цели.
     * Итеративно: если цель движется, к моменту прибытия она будет в другой точке.
     * dist / speed = время (тиков). Точка обновляется 4 раза — сходится.
     */
    private fun leadPosition(ship: ShipInSpace, targetId: String): Coordinates? {
        var targetPos = resolveTarget(targetId) ?: return null
        val speed = ship.velocity.magnitude.coerceAtLeast(0.5)
        repeat(4) {
            val dist = GridNavigator.distance(ship.coordinates, targetPos)
            val ticksToHit = (dist / speed).toLong()
            val next = resolveTarget(targetId, state.tick + ticksToHit) ?: return targetPos
            targetPos = next
        }
        return targetPos
    }

    override fun setAutopilotTargetById(targetId: String): OnCraftResult<SystemState> {
        val ship = playerShip()
            ?: return OnCraftResult.Failure(
                OnCraftError.EngineError("Player ship not found")
            )
        val coords = resolveTarget(targetId)
            ?: return OnCraftResult.Failure(
                OnCraftError.EngineError("Target not found: $targetId")
            )
        state = state.withShip(ship.withTargetObject(coords, targetId))
        return OnCraftResult.Success(state)
    }

    /**
     * Посадить на планету или луну, если рядом.
     */
    override fun canLand(targetId: String): Boolean {
        val ship = playerShip() ?: return false
        val tick = state.tick

        map.findPlanet(targetId)?.let { planet ->
            val pos = planet.positionAt(tick)
            return GridNavigator.distance(ship.coordinates, pos) <= 5.0
        }

        // Find moon by searching through all planets
        map.planets.forEach { planet ->
            planet.findMoon(targetId)?.let { moon ->
                val moonPos = planet.positionOfMoon(moon, tick)
                return GridNavigator.distance(ship.coordinates, moonPos) <= 5.0
            }
        }

        return false
    }

    /**
     * Очистить автопилот.
     */
    fun clearAutopilot(): OnCraftResult<SystemState> {
        val ship = playerShip()
            ?: return OnCraftResult.Failure(
                OnCraftError.EngineError("Player ship not found")
            )
        state = state.withShip(ship.copy(
            targetCoordinates = null,
            targetObjectId = null
        ))
        return OnCraftResult.Success(state)
    }

    /**
     * Переместить ship на позицию планеты/луны (после land).
     * Чтобы при takeoff ship стартовал от планеты, не от старой точки.
     */
    fun teleportPlayerTo(targetId: String): OnCraftResult<SystemState> {
        val ship = playerShip()
            ?: return OnCraftResult.Failure(
                OnCraftError.EngineError("Player ship not found")
            )
        val coords = resolveTarget(targetId)
            ?: return OnCraftResult.Failure(
                OnCraftError.EngineError("Target not found: $targetId")
            )
        state = state.withShip(ship.copy(
            coordinates = coords,
            velocity = Velocity.ZERO,
            targetCoordinates = null,
            targetObjectId = null
        ))
        return OnCraftResult.Success(state)
    }

    companion object {
        /**
         * Создать начальную сессию для системы.
         * Игрок появляется у jump point.
         */
        fun start(
            map: StarSystem,
            playerShip: org.oncraft.ship.model.ShipInstance,
            extraShips: List<ShipInSpace> = emptyList()
        ): SystemSession {
            val startCoords = map.jumpPoints.firstOrNull()?.coordinates
                ?: Coordinates(map.width / 2, map.height / 2)

            val shipInSpace = ShipInSpace(
                shipId = playerShip.id,
                ship = playerShip,
                coordinates = startCoords,
                velocity = Velocity.ZERO,
                heading = 0.0,
                controller = ControllerType.PLAYER_MANUAL,
                faction = "player"
            )

            val shipsMap = buildMap {
                put(playerShip.id, shipInSpace)
                extraShips.forEach { put(it.shipId, it) }
            }

            val systemState = SystemState(
                systemId = map.id,
                ships = shipsMap,
                tick = 0,
                paused = true
            )

            return SystemSession(map, playerShip.id, systemState)
        }
    }
}
