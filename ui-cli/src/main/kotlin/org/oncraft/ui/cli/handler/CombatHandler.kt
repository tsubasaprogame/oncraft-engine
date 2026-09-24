package org.oncraft.ui.cli.handler

import org.oncraft.combat.engine.CombatSession
import org.oncraft.combat.model.CombatState
import org.oncraft.core.errors.Result
import org.oncraft.entity.model.Coordinates
import org.oncraft.ui.cli.CliContext

/**
 * CLI debug-команды для проверки CombatSession.
 *
 * Не для production. В TD-20.0c будет GUI-оверлей.
 * Все методы возвращают String — для вывода через CLI.
 */
class CombatHandler(
    private val ctx: CliContext
) {

    fun handleStart(enemyShipId: String): String {
        if (ctx.combatSession != null) {
            return "Combat already active. Use combat.end first."
        }
        val session = ctx.systemSession
            ?: return "Not in system. Use enter <systemId> first."
        if (session.state.findShip(enemyShipId) == null) {
            return "Enemy '$enemyShipId' not found in system."
        }
        val playerShipId = session.playerShip()?.shipId
            ?: return "Player ship not found."

        val initial = CombatState(systemState = session.state)
        val combat = CombatSession(
            systemId = session.map.id,
            map = session.map,
            initialState = initial,
            playerIds = setOf(playerShipId)
        )
        when (val started = combat.startCombat()) {
            is Result.Failure -> return "Combat start failed: ${started.error.message}"
            is Result.Success -> { /* ok */ }
        }
        ctx.combatSession = combat
        return "Combat started. enemy=$enemyShipId player=$playerShipId phase=PLANNING. " +
            "Use combat.waypoint <x> <y>, combat.ready, combat.resolve."
    }

    fun handleWaypoint(x: Int, y: Int): String {
        val combat = ctx.combatSession ?: return "No active combat."
        val session = ctx.systemSession ?: return "Not in system."
        val playerShipId = session.playerShip()?.shipId
            ?: return "Player ship not found."
        return when (val r = combat.setWaypoint(playerShipId, Coordinates(x, y))) {
            is Result.Failure -> "Waypoint failed: ${r.error.message}"
            is Result.Success -> "Waypoint set to ($x, $y)."
        }
    }

    fun handleReady(): String {
        val combat = ctx.combatSession ?: return "No active combat."
        val session = ctx.systemSession ?: return "Not in system."
        val playerShipId = session.playerShip()?.shipId
            ?: return "Player ship not found."
        return when (val r = combat.setReady(playerShipId, true)) {
            is Result.Failure -> "Ready failed: ${r.error.message}"
            is Result.Success -> "Ready. Use combat.resolve to execute one combat tick."
        }
    }

    fun handleResolve(ticks: Int = 90): String {
        val combat = ctx.combatSession ?: return "No active combat."
        if (ticks <= 0) return "ticks must be > 0"

        val state = combat.state
        if (state.isPlanning) {
            when (val r = combat.startResolution()) {
                is Result.Failure -> return "Resolution failed: ${r.error.message}"
                is Result.Success -> { /* ok */ }
            }
        } else if (!state.isResolving) {
            return "Cannot resolve in phase=${state.phase}."
        }

        repeat(ticks) {
            when (combat.tick()) {
                is Result.Failure -> return@repeat
                is Result.Success -> { /* ok */ }
            }
        }

        ctx.systemSession?.replaceState(combat.state.systemState)
        val s = combat.state
        return "Resolved $ticks ticks. phase=${s.phase} turn=${s.turnNumber} " +
            "tickRemaining=${s.tickRemaining}/${s.resolutionTicksTotal}"
    }

    fun handleStatus(): String {
        val combat = ctx.combatSession ?: return "No active combat."
        val s = combat.state
        return "Combat: phase=${s.phase} turn=${s.turnNumber} " +
            "tickRemaining=${s.tickRemaining}/${s.resolutionTicksTotal} plans=${s.plans.size}"
    }

    fun handleEnd(): String {
        val combat = ctx.combatSession ?: return "No active combat."
        when (val r = combat.endCombat()) {
            is Result.Failure -> return "Combat end failed: ${r.error.message}"
            is Result.Success -> { /* ok */ }
        }
        ctx.systemSession?.replaceState(combat.state.systemState)
        ctx.combatSession = null
        return "Combat ended. Back to normal flight."
    }
}
