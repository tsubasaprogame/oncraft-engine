package org.oncraft.combat.engine

import org.oncraft.combat.model.CombatPhase
import org.oncraft.combat.model.CombatPlan
import org.oncraft.combat.model.CombatState
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.SystemState

/**
 * Сессия боя. Управляет фазами и тактом.
 *
 * Жизненный цикл:
 *   IDLE -> startCombat() -> PLANNING
 *   PLANNING -> setWaypoint(playerId, coords) *
 *   PLANNING -> setReady(playerId, true) *
 *   PLANNING -> startResolution() [когда все ready] -> RESOLVING
 *   RESOLVING -> tick() * [tickRemaining раз]
 *   RESOLVING -> когда tickRemaining == 0 -> auto-pause -> PLANNING (turnNumber + 1)
 *   любой -> endCombat() -> IDLE
 *
 * Manual pause и force-continue — на уровне UI, не здесь.
 */
class CombatSession(
    val systemId: String,
    private val map: StarSystem,
    initialState: CombatState,
    private val playerIds: Set<String>,
    private val engine: CombatEngine = CombatEngine()
) {
    init {
        require(systemId.isNotBlank()) { "systemId must not be blank" }
        require(playerIds.isNotEmpty()) { "playerIds must not be empty" }
        require(initialState.systemState.systemId == systemId) {
            "initialState.systemId (${initialState.systemState.systemId}) != session.systemId ($systemId)"
        }
    }

    var state: CombatState = initialState
        private set

    fun startCombat(): Result<CombatState> {
        if (!state.isIdle) {
            return Result.Failure(
                OnCraftError.EngineError("Combat already started (phase=${state.phase})")
            )
        }
        state = state.withPhase(CombatPhase.PLANNING)
        return Result.Success(state)
    }

    fun setWaypoint(playerId: String, coords: Coordinates): Result<CombatState> {
        if (!state.isPlanning) {
            return Result.Failure(
                OnCraftError.EngineError("Cannot set waypoint in phase=${state.phase}")
            )
        }
        if (playerId !in playerIds) {
            return Result.Failure(
                OnCraftError.EngineError("Unknown player: $playerId")
            )
        }
        val plan = state.planFor(playerId).withWaypoint(coords)
        state = state.withPlan(plan)
        return Result.Success(state)
    }

    fun setReady(playerId: String, ready: Boolean): Result<CombatState> {
        if (!state.isPlanning) {
            return Result.Failure(
                OnCraftError.EngineError("Cannot set ready in phase=${state.phase}")
            )
        }
        if (playerId !in playerIds) {
            return Result.Failure(
                OnCraftError.EngineError("Unknown player: $playerId")
            )
        }
        val plan = state.planFor(playerId).withReady(ready)
        state = state.withPlan(plan)
        return Result.Success(state)
    }

    fun startResolution(): Result<CombatState> {
        if (!state.isPlanning) {
            return Result.Failure(
                OnCraftError.EngineError("Cannot start resolution in phase=${state.phase}")
            )
        }
        if (!state.allReady(playerIds)) {
            return Result.Failure(
                OnCraftError.EngineError("Not all players ready")
            )
        }
        val withTargets = applyWaypoints(state.systemState)
        state = state.copy(
            systemState = withTargets,
            phase = CombatPhase.RESOLVING,
            tickRemaining = state.resolutionTicksTotal
        )
        return Result.Success(state)
    }

    fun tick(): Result<CombatState> {
        if (!state.isResolving) {
            return Result.Failure(
                OnCraftError.EngineError("Cannot tick in phase=${state.phase}")
            )
        }
        val newSystemState = engine.tick(state.systemState, map)
        val newTickRemaining = (state.tickRemaining - 1).coerceAtLeast(0)
        state = state.copy(
            systemState = newSystemState,
            tickRemaining = newTickRemaining
        )
        if (newTickRemaining == 0) {
            val clearedPlans = state.plans.mapValues { (_, p) -> p.cleared() }
            state = state.copy(
                phase = CombatPhase.PLANNING,
                turnNumber = state.turnNumber + 1,
                plans = clearedPlans
            )
        }
        return Result.Success(state)
    }

    fun endCombat(): Result<CombatState> {
        if (state.isIdle) {
            return Result.Failure(
                OnCraftError.EngineError("Combat is not active")
            )
        }
        state = state.copy(
            phase = CombatPhase.IDLE,
            tickRemaining = 0,
            plans = state.plans.mapValues { (_, p) -> p.cleared() }
        )
        return Result.Success(state)
    }

    private fun applyWaypoints(systemState: SystemState): SystemState {
        var result = systemState
        for ((playerId, plan) in state.plans) {
            val waypoint = plan.firstWaypoint ?: continue
            val shipId = playerId  // MVP: playerId == shipId (может измениться в TD-20.x)
            val ship = result.findShip(shipId) ?: continue
            result = result.withShip(ship.withTarget(waypoint))
        }
        return result
    }
}