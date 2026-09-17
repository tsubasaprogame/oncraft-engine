package org.oncraft.app.system

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result as OnCraftResult
import org.oncraft.entity.model.Coordinates
import org.oncraft.flight.engine.FlightEngine
import org.oncraft.flight.engine.ShipCommand
import org.oncraft.grid.model.GridNavigator
import org.oncraft.grid.model.SystemMap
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
    override val map: SystemMap,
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

    /**
     * Посадить на планету, если рядом. Пока возвращает true/false.
     */
    fun canLand(planetId: String): Boolean {
        val ship = playerShip() ?: return false
        val planet = map.findPlanet(planetId) ?: return false
        val dist = GridNavigator.distance(
            ship.coordinates, planet.coordinates
        )
        return dist <= planet.radius
    }

    companion object {
        /**
         * Создать начальную сессию для системы.
         * Игрок появляется у jump point.
         */
        fun start(map: SystemMap, playerShipName: String = "Scout Mk I"): SystemSession {
            val startCoords = map.jumpPoints.firstOrNull()?.coordinates
                ?: Coordinates(map.width / 2, map.height / 2)

            val shipId = ShipFactory.newId()
            val ship = ShipInstance(
                id = shipId,
                templateId = "scout",
                name = playerShipName,
                hullHp = 100,
                maxHullHp = 100,
                shieldHp = 50,
                maxShieldHp = 50,
                fuel = 20.0,
                maxFuel = 20.0,
                cargoCapacity = 10,
                speed = 5,
                stats = emptyMap()
            )

            val shipInSpace = ShipInSpace(
                shipId = shipId,
                ship = ship,
                coordinates = startCoords,
                velocity = Velocity.ZERO,
                heading = 0.0,
                controller = ControllerType.PLAYER_MANUAL,
                faction = "player"
            )

            val systemState = SystemState(
                systemId = map.systemId,
                ships = mapOf(shipId to shipInSpace),
                tick = 0,
                paused = true
            )

            return SystemSession(map, shipId, systemState)
        }
    }
}
