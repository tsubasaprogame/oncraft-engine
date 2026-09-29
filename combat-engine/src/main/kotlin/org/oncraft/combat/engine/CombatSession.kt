package org.oncraft.combat.engine

import org.oncraft.combat.model.CombatPhase
import org.oncraft.combat.model.CombatPlan
import org.oncraft.combat.model.CombatState
import org.oncraft.combat.model.NoOpWeaponResolver
import org.oncraft.combat.model.WeaponResolver
import org.oncraft.combat.model.AIPilot
import org.oncraft.combat.model.AiProfile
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
    private val eventBus: org.oncraft.event.model.EventBus? = null,
    private val engine: CombatEngine = CombatEngine(eventBus = eventBus),
    private val weaponResolver: WeaponResolver = NoOpWeaponResolver,
    private val aiProfileResolver: (String?) -> AiProfile? = { null },
    private val isHostile: (String?, String?) -> Boolean = { _, _ -> false }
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

    /**
     * c.2.7: waypoint с привязкой к движущемуся объекту.
     * Дальше SystemSession.tick() сам посчитает упреждение через resolveTargetFloat.
     */
    fun setWaypointObject(playerId: String, objectId: String, coords: Coordinates): Result<CombatState> {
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
        val plan = state.planFor(playerId).withWaypointObject(objectId, coords)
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

    /**
     * TD-20.1: выбор цели. MVP — один target на корабль.
     * null — снять цель.
     */
    fun setTarget(playerId: String, targetShipId: String?): Result<CombatState> {
        if (!state.isPlanning) {
            return Result.Failure(
                OnCraftError.EngineError("Cannot set target in phase=${state.phase}")
            )
        }
        if (playerId !in playerIds) {
            return Result.Failure(
                OnCraftError.EngineError("Unknown player: $playerId")
            )
        }
        if (targetShipId != null && state.systemState.findShip(targetShipId) == null) {
            return Result.Failure(
                OnCraftError.EngineError("Target ship not found: $targetShipId")
            )
        }
        val plan = state.planFor(playerId).withTarget(targetShipId)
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
        // TD-20.5: заполнить AI-планы для NPC перед резолюцией.
        fillAiPlans()
        val withTargets = applyWaypoints(state.systemState)
        state = state.copy(
            systemState = withTargets,
            phase = CombatPhase.RESOLVING,
            tickRemaining = state.resolutionTicksTotal
        )
        return Result.Success(state)
    }

    /**
     * TD-20.5: для каждого NPC в бою вызвать AIPilot.fillPlan
     * и добавить план в state.plans. Игроки (playerIds) пропускаются.
     */
    private fun fillAiPlans() {
        var newPlans = state.plans
        for (ship in state.systemState.ships.values) {
            if (ship.shipId in playerIds) continue
            if (!ship.isAlive) continue
            val profile = aiProfileResolver(ship.faction) ?: continue
            val aiPlan = AIPilot.fillPlan(
                state = state.systemState,
                shipId = ship.shipId,
                profile = profile,
                playerIds = playerIds,
                weaponResolver = weaponResolver,
                isHostile = isHostile,
                width = map.width,
                height = map.height,
                lastAttackers = state.lastAttackers,
                jumpPoints = map.jumpPoints
            )
            if (aiPlan != null) {
                newPlans = newPlans + (aiPlan.playerId to aiPlan)
            }
        }
        state = state.copy(plans = newPlans)
    }

    fun tick(): Result<CombatState> {
        if (!state.isResolving) {
            return Result.Failure(
                OnCraftError.EngineError("Cannot tick in phase=${state.phase}")
            )
        }
        if (state.tickRemaining == state.resolutionTicksTotal) {
            System.err.println("[Combat] turn ${state.turnNumber} RESOLVING starts")
        }
        else if (state.tickRemaining % 30 == 0) {
            System.err.println("[Combat] tick remaining=${state.tickRemaining}")
        }

        // TD-20.1: fire resolution — только на ПЕРВОМ тике RESOLVING.
        val isFirstTick = state.tickRemaining == state.resolutionTicksTotal
        val afterFireState: SystemState
        val shots: List<org.oncraft.combat.model.Shot>
        if (isFirstTick) {
            val (s, sh) = engine.resolveFire(
                systemState = state.systemState,
                plans = state.plans,
                weaponResolver = weaponResolver,
                map = map
            )
            afterFireState = s
            shots = sh
            System.err.println("[Combat] turn ${state.turnNumber} fired ${sh.size} shots")
        } else {
            afterFireState = state.systemState
            shots = state.lastShots
        }

        val newSystemState = engine.tick(afterFireState, map)
        val newTickRemaining = (state.tickRemaining - 1).coerceAtLeast(0)
        // TD-20.8d: обновить lastAttackers из выстрелов.
        var updatedState = state.copy(
            systemState = newSystemState,
            tickRemaining = newTickRemaining,
            lastShots = shots
        )
        for (s in shots) {
            updatedState = updatedState.withLastAttacker(s.targetId, s.shooterId)
        }
        state = updatedState
        if (newTickRemaining == 0) {
            val clearedPlans = state.plans.mapValues { (_, p) -> p.cleared() }
            state = state.copy(
                phase = CombatPhase.PLANNING,
                turnNumber = state.turnNumber + 1,
                plans = clearedPlans,
                lastShots = emptyList()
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
        // TD-20.0c.2 fix: нельзя прервать RESOLVING. Сетевой контракт §7.13 #9: отмена — только Planning.
        if (state.isResolving) {
            return Result.Failure(
                OnCraftError.EngineError("Cannot end combat during resolution")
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
            // c.2.7: если waypoint привязан к объекту — используем withTargetObject,
            // иначе SystemSession.tick() не применит упреждение.
            val objId = plan.waypointObjectId
            val waypoint = if (objId != null) {
                val currentPos = resolveObjectPosition(objId, systemState) ?: plan.firstWaypoint
                currentPos ?: continue
            } else {
                plan.firstWaypoint ?: continue
            }
            val shipId = playerId  // MVP: playerId == shipId (может измениться в TD-20.x)
            val ship = result.findShip(shipId) ?: continue
            result = if (objId != null) {
                result.withShip(ship.withTargetObject(waypoint, objId))
            } else {
                result.withShip(ship.withTarget(waypoint))
            }
        }
        return result
    }

    /** c.2.7: текущая позиция объекта по id (планета/луна/станция/прыжок). */
    private fun resolveObjectPosition(objectId: String, systemState: SystemState): Coordinates? {
        val tick = systemState.tick
        map.findPlanet(objectId)?.let { return it.positionAt(tick) }
        map.planets.forEach { p ->
            p.findMoon(objectId)?.let { return p.positionOfMoon(it, tick) }
        }
        map.findStation(objectId)?.let { return it.positionAt(tick) }
        return null
    }
}