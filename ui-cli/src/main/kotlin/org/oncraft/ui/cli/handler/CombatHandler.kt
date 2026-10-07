package org.oncraft.ui.cli.handler

import org.oncraft.core.errors.Result
import org.oncraft.entity.model.Coordinates
import org.oncraft.session.api.FlightSession
import org.oncraft.session.api.WorldPhase
import org.oncraft.ui.cli.CliContext

/**
 * CLI debug-команды для проверки боя.
 *
 * TD-63 шаг 5: бой больше не отдельная сессия — он часть FlightSession
 * (единый цикл с миром). Работаем через интерфейс, без зависимости от :slices-session.
 *
 * Не для production. Все методы возвращают String — для вывода через CLI.
 */
class CombatHandler(
    private val ctx: CliContext
) {

    private fun session(): FlightSession? = ctx.systemSession

    fun handleStart(enemyShipId: String): String {
        val session = session() ?: return "Not in system. Use enter <systemId> first."
        if (session.inCombat) {
            return "Combat already active. Use combat.end first."
        }
        if (session.state.findShip(enemyShipId) == null) {
            return "Enemy '$enemyShipId' not found in system."
        }
        return when (val started = session.startCombat(enemyShipId)) {
            is Result.Failure -> "Combat start failed: ${started.error.message}"
            is Result.Success -> "Combat started. enemy=$enemyShipId " +
                "phase=${started.value.phase}. " +
                "Use combat.waypoint <x> <y>, combat.ready, combat.resolve."
        }
    }

    fun handleWaypoint(x: Int, y: Int): String {
        val session = session() ?: return "Not in system."
        if (!session.inCombat) return "No active combat."
        return when (val r = session.combatSetWaypoint(Coordinates(x, y))) {
            is Result.Failure -> "Waypoint failed: ${r.error.message}"
            is Result.Success -> "Waypoint set to ($x, $y)."
        }
    }

    fun handleReady(): String {
        val session = session() ?: return "Not in system."
        if (!session.inCombat) return "No active combat."
        // TD-63 шаг 5: «ready» = начать ход.
        return when (val r = session.startTurn()) {
            is Result.Failure -> "Ready failed: ${r.error.message}"
            is Result.Success -> "Ready. Use combat.resolve to execute combat ticks."
        }
    }

    fun handleResolve(ticks: Int = 90): String {
        val session = session() ?: return "Not in system."
        if (!session.inCombat) return "No active combat."
        if (ticks <= 0) return "ticks must be > 0"

        if (session.worldPhase == WorldPhase.PLANNING) {
            when (val r = session.startTurn()) {
                is Result.Failure -> return "Resolution failed: ${r.error.message}"
                is Result.Success -> { /* ok */ }
            }
        }

        val total = session.combatState?.resolutionTicksTotal ?: ticks
        repeat(ticks) { session.tick(1) }

        val s = session.combatState
        return "Resolved $ticks ticks. phase=${s?.phase} turn=${s?.turnNumber} " +
            "tickRemaining=${s?.tickRemaining}/$total"
    }

    fun handleStatus(): String {
        val session = session() ?: return "Not in system."
        val s = session.combatState ?: return "No active combat."
        return "Combat: phase=${s.phase} turn=${s.turnNumber} " +
            "tickRemaining=${s.tickRemaining}/${s.resolutionTicksTotal} plans=${s.plans.size} " +
            "worldPhase=${session.worldPhase}"
    }

    fun handleEnd(): String {
        val session = session() ?: return "Not in system."
        if (!session.inCombat) return "No active combat."
        return when (val r = session.endCombat()) {
            is Result.Failure -> "Combat end failed: ${r.error.message}"
            is Result.Success -> "Combat ended. Back to normal flight."
        }
    }
}