package org.oncraft.session.api

import org.oncraft.core.errors.Result
import org.oncraft.entity.model.Coordinates
import org.oncraft.flight.engine.ShipCommand
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.tick.model.GameTime
import org.oncraft.tick.model.TimeScale

/**
 * Интерфейс сессии полёта для :ui-cli.
 * Реализуется SystemSession из :app.
 * Позволяет :ui-cli работать с сессией без зависимости от :app.
 */
interface FlightSession {
    val map: StarSystem
    val state: SystemState
    val gameTime: GameTime
    fun playerShip(): ShipInSpace?
    fun applyCommand(command: ShipCommand): Result<SystemState>
    fun setAutopilotTarget(target: Coordinates): Result<SystemState>
    fun setAutopilotTargetById(targetId: String): Result<SystemState>
    fun canLand(targetId: String): Boolean
    fun tick(n: Int): Result<SystemState>
    fun setTimeScale(scale: TimeScale)

    /**
     * Заменить SystemState целиком. Используется CombatSession write-back.
     * Не трогает time, map, playerShipId.
     */
    fun replaceState(newState: SystemState)
}
