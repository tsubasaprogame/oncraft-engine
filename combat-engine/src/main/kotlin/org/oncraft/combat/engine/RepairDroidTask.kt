package org.oncraft.combat.engine

import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.tick.model.ScheduledTask

/**
 * Repair droid regeneration task.
 *
 * Applies hull repair based on `repairRate` stat from ship modules.
 * Runs at a fixed interval (default: every combat turn = 90 ticks at 30 Hz).
 *
 * This is the SECOND consumer of TickScheduler, justifying:
 * - `priority` field (combat=10, repair_droid=20)
 * - Self-executing Scheduler (no `when` branches)
 *
 * Priority is 20 (after combat=10) because:
 * - CombatEngine.tick() moves ships and applies damage
 * - Repair droid should heal AFTER movement/damage, not before
 * - If repair ran first, ships would heal before taking damage → broken balance
 *
 * IMPORTANT: Uses absolute tick modulo (`tick % intervalTicks == 0`)
 * instead of relative interval tracking. This is because CombatTickTask
 * runs every tick and would reset the scheduler's lastRunTick counter,
 * preventing RepairDroidTask from ever running with relative intervals.
 */
class RepairDroidTask(
    private val intervalTicksParam: Int = 90, // combatTurns(1) = 90 ticks at 30 Hz
) : ScheduledTask {

    override val id = "repair_droid"
    override val priority = 20
    override val intervalTicks = intervalTicksParam
    override val enabled = true
    override val isActive = true

    override fun onTick(tick: Int, state: Any): Any {
        val systemState = state as? SystemState ?: return state

        // TD-161: regen once per combat turn (tick % 90 == 0)
        // Using absolute tick modulo, not scheduler interval.
        // See class KDoc for why.
        if (systemState.tick % intervalTicksParam.toLong() != 0L) {
            return state
        }

        val repairedShips = systemState.ships.mapValues { (_, ship) ->
            val rate = ship.ship.stats["repairRate"] ?: 0
            if (rate > 0 && ship.ship.hullHp in 1 until ship.ship.maxHullHp) {
                ship.withShip(ship.ship.repairHull(rate))
            } else {
                ship
            }
        }

        return systemState.copy(ships = repairedShips)
    }
}
