package org.oncraft.tick.model

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/**
 * Contract tests for TickScheduler.
 *
 * Verifies that Scheduler doesn't break promises to tasks:
 * - shouldRun() correctly gates execution
 * - priority ordering is deterministic
 * - lastRunTicks are updated atomically
 */
class SchedulerContractTest {

    @Test
    fun `scheduler invokes task only when shouldRun is true`() {
        // 2 tasks: interval=1 (combat) and interval=2 (repair)
        // Run 10 ticks
        // Verify: combat called 10 times, repair called 5 times (ticks 2,4,6,8,10)
        val scheduler = TickScheduler()

        var combatCount = 0
        var repairCount = 0

        scheduler.register(object : ScheduledTask {
            override val id = "combat"
            override val priority = 10
            override val intervalTicks = 1
            override val enabled = true
            override val isActive = true
            override fun onTick(tick: Int, state: Any): Any {
                combatCount++
                return state
            }
        })

        scheduler.register(object : ScheduledTask {
            override val id = "repair"
            override val priority = 20
            override val intervalTicks = 2
            override val enabled = true
            override val isActive = true
            override fun onTick(tick: Int, state: Any): Any {
                repairCount++
                return state
            }
        })

        for (tick in 1..10) {
            scheduler.processTick(tick, "state")
        }

        assertEquals(10, combatCount, "combat should run every tick")
        assertEquals(5, repairCount, "repair should run every 2 ticks")
    }

    @Test
    fun `scheduler never invokes inactive task`() {
        // CombatTickTask in PLANNING phase
        // Run 10 ticks
        // Verify: combat.onTick NOT called even once
        val scheduler = TickScheduler()

        var invokeCount = 0

        scheduler.register(object : ScheduledTask {
            override val id = "inactive"
            override val priority = 10
            override val intervalTicks = 1
            override val enabled = true
            override val isActive = false // PLANNING phase
            override fun onTick(tick: Int, state: Any): Any {
                invokeCount++
                return state
            }
        })

        for (tick in 1..10) {
            scheduler.processTick(tick, "state")
        }

        assertEquals(0, invokeCount, "inactive task should never run")
    }

    @Test
    fun `scheduler order is deterministic by priority`() {
        // combat (priority=10), repair (priority=20)
        // Run 1 tick
        // Verify: call order = [combat, repair], NOT [repair, combat]
        val scheduler = TickScheduler()

        val order = mutableListOf<String>()

        scheduler.register(object : ScheduledTask {
            override val id = "repair"
            override val priority = 20
            override val intervalTicks = 1
            override val enabled = true
            override val isActive = true
            override fun onTick(tick: Int, state: Any): Any {
                order.add("repair")
                return state
            }
        })

        scheduler.register(object : ScheduledTask {
            override val id = "combat"
            override val priority = 10
            override val intervalTicks = 1
            override val enabled = true
            override val isActive = true
            override fun onTick(tick: Int, state: Any): Any {
                order.add("combat")
                return state
            }
        })

        scheduler.processTick(0, "state")

        assertEquals(listOf("combat", "repair"), order, "lower priority runs first")
    }

    @Test
    fun `scheduler updates lastRunTicks after each invocation`() {
        // Task with interval=2
        // Run 5 ticks (1,2,3,4,5)
        // Task runs at ticks 1 (first), 3 (1+2), 5 (3+2)
        // Verify: lastRunTicks[task.id] == 5 (last run at tick 5)
        val scheduler = TickScheduler()

        scheduler.register(DefaultScheduledTask("interval-task", priority = 10, intervalTicks = 2))

        for (tick in 1..5) {
            scheduler.processTick(tick, "state")
        }

        // Should have run at ticks 1, 3, 5
        assertEquals(5, scheduler.lastRunTick("interval-task"), "lastRunTick should be 5")
    }
}
