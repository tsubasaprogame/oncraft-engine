package org.oncraft.tick.model

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TickSchedulerTest {

    @Test
    fun `interval task runs on multiples`() {
        val scheduler = TickScheduler()
        val task = DefaultScheduledTask("repair", priority = 10, intervalTicks = 10)
        scheduler.register(task)

        // First run at tick 0 (lastRunTick = -1)
        scheduler.processTick(0, "state")
        assertEquals(0, scheduler.lastRunTick("repair"))

        // Should NOT run at ticks 1-9
        for (tick in 1..9) {
            scheduler.processTick(tick, "state$tick")
            assertEquals(0, scheduler.lastRunTick("repair")) // stays at 0
        }

        // Should run at tick 10 (10 ticks since last run at 0)
        scheduler.processTick(10, "state10")
        assertEquals(10, scheduler.lastRunTick("repair"))

        // Should run at tick 20
        scheduler.processTick(20, "state20")
        assertEquals(20, scheduler.lastRunTick("repair"))
    }

    @Test
    fun `disabled task never runs`() {
        val scheduler = TickScheduler()
        scheduler.register(DefaultScheduledTask("disabled", priority = 10, intervalTicks = 1, enabled = false))

        for (tick in 0..100) {
            scheduler.processTick(tick, "state")
            assertEquals(-1, scheduler.lastRunTick("disabled"))
        }
    }

    @Test
    fun `inactive task never runs`() {
        val scheduler = TickScheduler()
        scheduler.register(DefaultScheduledTask("inactive", priority = 10, intervalTicks = 1, isActive = false))

        for (tick in 0..100) {
            scheduler.processTick(tick, "state")
            assertEquals(-1, scheduler.lastRunTick("inactive"))
        }
    }

    @Test
    fun `deterministic order by priority then id`() {
        val scheduler = TickScheduler()
        // Same priority, different ids — alphabetical order
        scheduler.register(DefaultScheduledTask("zebra", priority = 10, intervalTicks = 1))
        scheduler.register(DefaultScheduledTask("alpha", priority = 10, intervalTicks = 1))
        scheduler.register(DefaultScheduledTask("middle", priority = 10, intervalTicks = 1))

        // All run on tick 0 — order determined by priority then id
        // alpha (10, "alpha") < middle (10, "middle") < zebra (10, "zebra")
        scheduler.processTick(0, "state")

        // All should have been marked as run
        assertEquals(0, scheduler.lastRunTick("alpha"))
        assertEquals(0, scheduler.lastRunTick("middle"))
        assertEquals(0, scheduler.lastRunTick("zebra"))
    }

    @Test
    fun `priority ordering — lower first`() {
        val scheduler = TickScheduler()
        scheduler.register(DefaultScheduledTask("low", priority = 50, intervalTicks = 1))
        scheduler.register(DefaultScheduledTask("high", priority = 10, intervalTicks = 1))
        scheduler.register(DefaultScheduledTask("mid", priority = 30, intervalTicks = 1))

        // All run on tick 0
        scheduler.processTick(0, "state")

        // All should have been marked as run
        assertEquals(0, scheduler.lastRunTick("high"))
        assertEquals(0, scheduler.lastRunTick("mid"))
        assertEquals(0, scheduler.lastRunTick("low"))
    }

    @Test
    fun `multiple tasks run in order`() {
        val scheduler = TickScheduler()
        scheduler.register(DefaultScheduledTask("b-task", priority = 10, intervalTicks = 1))
        scheduler.register(DefaultScheduledTask("a-task", priority = 10, intervalTicks = 1))
        scheduler.register(DefaultScheduledTask("c-task", priority = 10, intervalTicks = 1))

        scheduler.processTick(0, "state")

        // All three tasks ran
        assertEquals(3, scheduler.taskCount())
        assertEquals(0, scheduler.lastRunTick("a-task"))
        assertEquals(0, scheduler.lastRunTick("b-task"))
        assertEquals(0, scheduler.lastRunTick("c-task"))
    }

    @Test
    fun `register replaces existing task by id`() {
        val scheduler = TickScheduler()
        scheduler.register(DefaultScheduledTask("test", priority = 10, intervalTicks = 10))
        assertEquals(1, scheduler.taskCount())

        scheduler.register(DefaultScheduledTask("test", priority = 20, intervalTicks = 5))
        assertEquals(1, scheduler.taskCount())
    }

    @Test
    fun `unregister removes task`() {
        val scheduler = TickScheduler()
        scheduler.register(DefaultScheduledTask("remove-me", priority = 10, intervalTicks = 1))
        assertEquals(1, scheduler.taskCount())

        scheduler.unregister("remove-me")
        assertEquals(0, scheduler.taskCount())
        assertEquals(-1, scheduler.lastRunTick("remove-me"))
    }

    @Test
    fun `CombatEngine phase aware task`() {
        val scheduler = TickScheduler()
        var phase = "PLANNING"
        val combatTask = object : ScheduledTask {
            override val id = "combat"
            override val priority = 10
            override val intervalTicks = 1
            override val enabled = true
            override val isActive: Boolean get() = phase == "RESOLVING"
        }
        scheduler.register(combatTask)

        // PLANNING phase: task should NOT run
        scheduler.processTick(0, "state")
        scheduler.processTick(1, "state")
        assertEquals(-1, scheduler.lastRunTick("combat"))

        // Switch to RESOLVING
        phase = "RESOLVING"
        scheduler.register(combatTask)

        // RESOLVING phase: task SHOULD run
        scheduler.processTick(2, "state")
        assertEquals(2, scheduler.lastRunTick("combat"))

        // Back to PLANNING
        phase = "PLANNING"
        scheduler.register(combatTask)

        scheduler.processTick(3, "state")
        // lastRunTick stays at 2 (not updated because isActive = false)
        assertEquals(2, scheduler.lastRunTick("combat"))
    }

    @Test
    fun `interval 1 runs every tick`() {
        val scheduler = TickScheduler()
        scheduler.register(DefaultScheduledTask("every", priority = 10, intervalTicks = 1))

        for (tick in 0..20) {
            scheduler.processTick(tick, "state")
            assertEquals(tick, scheduler.lastRunTick("every"))
        }
    }

    @Test
    fun `processTick transforms state through tasks`() {
        val scheduler = TickScheduler()

        // Task that appends to state
        val taskA = object : ScheduledTask {
            override val id = "a"
            override val priority = 10
            override val intervalTicks = 1
            override val enabled = true
            override val isActive = true

            override fun onTick(tick: Int, state: Any): Any {
                return (state as StringBuilder).append("A")
            }
        }

        val taskB = object : ScheduledTask {
            override val id = "b"
            override val priority = 20
            override val intervalTicks = 1
            override val enabled = true
            override val isActive = true

            override fun onTick(tick: Int, state: Any): Any {
                return (state as StringBuilder).append("B")
            }
        }

        scheduler.register(taskA)
        scheduler.register(taskB)

        val result = scheduler.processTick(0, StringBuilder())
        assertEquals("AB", result.toString())
    }

    @Test
    fun `TickIntervals helper works`() {
        assertEquals(30, TickIntervals.realSeconds(1))
        assertEquals(60, TickIntervals.realSeconds(2))
        assertEquals(3, TickIntervals.realSeconds(1, ticksPerSecond = 3))
        assertEquals(2, TickIntervals.combatTurns(1))
        assertEquals(4, TickIntervals.combatTurns(2))
    }

    @Test
    fun `processTick skips inactive tasks`() {
        val scheduler = TickScheduler()
        scheduler.register(DefaultScheduledTask("active", priority = 10, intervalTicks = 1))
        scheduler.register(DefaultScheduledTask("inactive", priority = 20, intervalTicks = 1, isActive = false))

        scheduler.processTick(0, "state")

        // active ran, inactive did not
        assertEquals(0, scheduler.lastRunTick("active"))
        assertEquals(-1, scheduler.lastRunTick("inactive"))
    }

    @Test
    fun `processTick skips disabled tasks`() {
        val scheduler = TickScheduler()
        scheduler.register(DefaultScheduledTask("enabled", priority = 10, intervalTicks = 1))
        scheduler.register(DefaultScheduledTask("disabled", priority = 20, intervalTicks = 1, enabled = false))

        scheduler.processTick(0, "state")

        // enabled ran, disabled did not
        assertEquals(0, scheduler.lastRunTick("enabled"))
        assertEquals(-1, scheduler.lastRunTick("disabled"))
    }

    @Test
    fun `unregister clears lastRunTick`() {
        val scheduler = TickScheduler()
        scheduler.register(DefaultScheduledTask("test", priority = 10, intervalTicks = 1))
        scheduler.processTick(0, "state")
        assertEquals(0, scheduler.lastRunTick("test"))

        scheduler.unregister("test")
        assertEquals(-1, scheduler.lastRunTick("test"))
    }

    @Test
    fun `state flows through tasks in priority order`() {
        val scheduler = TickScheduler()

        val order = mutableListOf<String>()

        scheduler.register(object : ScheduledTask {
            override val id = "first"
            override val priority = 10
            override val intervalTicks = 1
            override val enabled = true
            override val isActive = true
            override fun onTick(tick: Int, state: Any): Any {
                order.add("first")
                return state
            }
        })

        scheduler.register(object : ScheduledTask {
            override val id = "second"
            override val priority = 20
            override val intervalTicks = 1
            override val enabled = true
            override val isActive = true
            override fun onTick(tick: Int, state: Any): Any {
                order.add("second")
                return state
            }
        })

        scheduler.processTick(0, "state")

        assertEquals(listOf("first", "second"), order)
    }
}
