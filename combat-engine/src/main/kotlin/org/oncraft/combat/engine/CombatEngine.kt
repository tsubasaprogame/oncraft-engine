package org.oncraft.combat.engine

import org.oncraft.flight.engine.FlightEngine
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.SystemState

/**
 * Движок боя: один логический тик системы.
 *
 * Переиспользует FlightEngine для автопилота и движения.
 * Никакой стрельбы в TD-20.0.
 */
class CombatEngine(
    private val flightEngine: FlightEngine = FlightEngine()
) {
    fun tick(systemState: SystemState, map: StarSystem): SystemState {
        // 1. Автопилот для кораблей с targetCoordinates
        val withAutopilot = systemState.copy(
            ships = systemState.ships.mapValues { (_, ship) ->
                if (ship.targetCoordinates != null) {
                    flightEngine.autopilotTick(ship, map)
                } else ship
            }
        )
        // 2. Глобальный tick (движение по velocity)
        return flightEngine.tick(withAutopilot, map)
    }
}