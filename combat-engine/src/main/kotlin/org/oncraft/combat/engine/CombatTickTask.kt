package org.oncraft.combat.engine

import org.oncraft.combat.model.CombatPhase
import org.oncraft.combat.model.CombatState
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.SystemState
import org.oncraft.tick.model.ScheduledTask

/**
 * ScheduledTask wrapper for CombatEngine.
 *
 * Integrates CombatEngine.tick() with TickScheduler:
 * - `isActive` = (combatState?.phase == RESOLVING)
 * - `intervalTicks` = 1 (every tick during RESOLVING)
 * - `priority` = 10 (executes before repair_droid)
 *
 * The actual tick logic (flight engine + autopilot + retarget) is delegated
 * to CombatEngine.tick(). The scheduler decides WHEN to call it
 * based on phase and interval.
 *
 * Repair droid regen is handled by RepairDroidTask (priority=20).
 *
 * Note: resolveFire() is NOT part of this task — it's a one-shot
 * called on the first tick of RESOLVING, outside the scheduler.
 */
class CombatTickTask(
    private val combatEngine: CombatEngine,
    private val getCombatState: () -> CombatState?,
    private val getMap: () -> StarSystem,
) : ScheduledTask {

    override val id = "combat"
    override val priority = 10
    override val intervalTicks = 1
    override val enabled = true

    override val isActive: Boolean
        get() = getCombatState()?.phase == CombatPhase.RESOLVING

    override fun onTick(tick: Int, state: Any): Any {
        val systemState = state as? SystemState ?: return state
        return combatEngine.tick(
            systemState = systemState,
            map = getMap(),
        )
    }
}
