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

    // === TD-63 шаг 5: единый цикл мира и боя ===

    /** Текущая фаза единого цикла. */
    val worldPhase: WorldPhase

    /** Тиков осталось в текущем ходу. */
    val worldTickRemaining: Int

    /** Бой активен. Замена старого `combatSession != null`. */
    val inCombat: Boolean

    /** Состояние боя или null. */
    val combatState: org.oncraft.combat.model.CombatState?

    /** Начать ход: PLANNING -> RESOLVING. Единый вход и для боя, и для мира. */
    fun startTurn(): Result<SystemState>

    /** Отложенная пауза: ход доигрывается до конца, потом PLANNING. */
    fun requestPauseAfterTurn()

    /** Начать бой в этой же сессии. */
    fun startCombat(enemyShipId: String): Result<org.oncraft.combat.model.CombatState>

    /** Завершить бой. В RESOLVING возвращает Failure. */
    fun endCombat(): Result<org.oncraft.combat.model.CombatState>

    /** Waypoint игроку в бою. */
    fun combatSetWaypoint(coords: Coordinates): Result<org.oncraft.combat.model.CombatState>

    /** Waypoint с привязкой к объекту (планета/луна). */
    fun combatSetWaypointObject(objectId: String, coords: Coordinates): Result<org.oncraft.combat.model.CombatState>

    /** Выбор цели в бою. null — снять цель. */
    fun combatSetTarget(targetShipId: String?): Result<org.oncraft.combat.model.CombatState>

    /** TD-66: очистить автопилот игрока (отмена waypoint). */
    fun clearAutopilot(): Result<SystemState>
}
