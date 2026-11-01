package org.oncraft.combat.engine

import org.oncraft.combat.model.CombatPhase
import org.oncraft.combat.model.CombatState
import org.oncraft.system.state.SystemState
import org.oncraft.tick.model.ScheduledTask
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class CombatTickTaskTest {

    private val emptyState = SystemState(systemId = "test")

    private fun makeState(phase: CombatPhase) = CombatState(
        systemState = emptyState,
        phase = phase,
        turnNumber = 1,
        combatTickSeconds = 3.0,
        tickRemaining = if (phase == CombatPhase.RESOLVING) 90 else 0,
        plans = emptyMap(),
        lastShots = emptyList()
    )

    @Test
    fun `ScheduledTask properties are correct`() {
        val task = CombatTickTask(
            combatEngine = CombatEngine(),
            getCombatState = { makeState(CombatPhase.RESOLVING) },
            getMap = { TODO() },
        )

        assertEquals("combat", task.id)
        assertEquals(10, task.priority)
        assertEquals(1, task.intervalTicks)
        assertTrue(task.enabled)
    }

    @Test
    fun `scheduledTask isActive when RESOLVING`() {
        val task = CombatTickTask(
            combatEngine = CombatEngine(),
            getCombatState = { makeState(CombatPhase.RESOLVING) },
            getMap = { TODO() },
        )

        assertTrue(task.isActive)
        assertTrue(task.shouldRun(0, -1))
    }

    @Test
    fun `scheduledTask isInactive when PLANNING`() {
        val task = CombatTickTask(
            combatEngine = CombatEngine(),
            getCombatState = { makeState(CombatPhase.PLANNING) },
            getMap = { TODO() },
        )

        assertFalse(task.isActive)
        assertFalse(task.shouldRun(0, -1))
    }

    @Test
    fun `scheduledTask isInactive when null combatState`() {
        val task = CombatTickTask(
            combatEngine = CombatEngine(),
            getCombatState = { null },
            getMap = { TODO() },
        )

        assertFalse(task.isActive)
        assertFalse(task.shouldRun(0, -1))
    }

    @Test
    fun `scheduledTask phase changes dynamically`() {
        var phase = CombatPhase.PLANNING

        val task = CombatTickTask(
            combatEngine = CombatEngine(),
            getCombatState = { makeState(phase) },
            getMap = { TODO() },
        )

        // PLANNING: not active
        assertFalse(task.isActive)

        // Switch to RESOLVING
        phase = CombatPhase.RESOLVING
        assertTrue(task.isActive)

        // Back to PLANNING
        phase = CombatPhase.PLANNING
        assertFalse(task.isActive)
    }

    @Test
    fun `onTick returns state unchanged when not SystemState`() {
        val task = CombatTickTask(
            combatEngine = CombatEngine(),
            getCombatState = { makeState(CombatPhase.RESOLVING) },
            getMap = { TODO() },
        )

        val result = task.onTick(0, "not a system state")
        assertEquals("not a system state", result)
    }
}
