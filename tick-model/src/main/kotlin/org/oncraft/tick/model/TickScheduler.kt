package org.oncraft.tick.model

import kotlin.comparisons.thenBy

/**
 * Centralized tick scheduler for periodic tasks.
 *
 * Deterministic: tasks sorted by `priority` (ascending), then by `id` (alphabetical).
 * Self-executing: Scheduler calls `task.onTick()` directly — no `when` branches in callers.
 *
 * Usage:
 * ```
 * val scheduler = TickScheduler()
 * scheduler.register(combatTask)
 * scheduler.register(repairDroidTask)
 *
 * // On each game tick — ONE call:
 * state = scheduler.processTick(currentTick, state)
 * ```
 *
 * Phase-aware: tasks with `isActive = false` are skipped.
 * Used by CombatEngine (phase == RESOLVING) to integrate with the phase machine.
 */
class TickScheduler {

    private val tasks = mutableListOf<ScheduledTask>()
    private val lastRunTicks = mutableMapOf<String, Int>()

    /** Register a task. Idempotent by id — replaces existing task with same id. */
    fun register(task: ScheduledTask) {
        val idx = tasks.indexOfFirst { it.id == task.id }
        if (idx >= 0) {
            tasks[idx] = task
        } else {
            tasks.add(task)
        }
    }

    /** Remove a task by id. No-op if not found. */
    fun unregister(taskId: String) {
        tasks.removeAll { it.id == taskId }
        lastRunTicks.remove(taskId)
    }

    /**
     * Atomic tick + execute + update lastRunTick.
     *
     * 1. Sort tasks by priority (ascending), then by id (alphabetical).
     * 2. Filter tasks where shouldRun() == true.
     * 3. Call task.onTick() for each running task.
     * 4. Update lastRunTick for each executed task.
     *
     * All steps are atomic — no window between execution and marking.
     *
     * @param tick current game tick
     * @param state current system state (transformed by each task)
     * @return transformed state after all running tasks executed
     */
    fun processTick(tick: Int, state: Any): Any {
        val running = tasks
            .sortedWith(compareBy<ScheduledTask> { it.priority }.thenBy { it.id })
            .filter { it.shouldRun(tick, lastRunTicks[it.id] ?: -1) }

        var result = state
        for (task in running) {
            result = task.onTick(tick, result)
            lastRunTicks[task.id] = tick
        }
        return result
    }

    /** Return current task count (for testing). */
    fun taskCount(): Int = tasks.size

    /** Return lastRunTick for a task (for testing). */
    fun lastRunTick(taskId: String): Int = lastRunTicks[taskId] ?: -1
}
