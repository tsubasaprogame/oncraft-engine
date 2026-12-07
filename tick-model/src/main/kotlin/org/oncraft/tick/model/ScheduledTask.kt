package org.oncraft.tick.model

/**
 * A periodic task managed by TickScheduler.
 *
 * Tasks are executed in deterministic order: sorted by `priority` (ascending),
 * then by `id` (alphabetical) for equal priorities.
 *
 * A task runs when ALL conditions are met:
 * 1. `enabled` == true
 * 2. `isActive` == true (e.g., CombatEngine only during RESOLVING phase)
 * 3. `intervalTicks` elapsed since last run (or first run: lastRunTick < 0)
 *
 * ## Stage B: Scheduler owns execution
 *
 * TickScheduler calls `onTick()` directly — no `when` branches in SystemSession.
 * Each task is self-contained: it knows what state to read and what to return.
 *
 * Default `onTick()` returns state unchanged (no-op). Override for custom logic.
 */
interface ScheduledTask {

    /** Unique identifier. Sorted alphabetically for equal priorities. */
    val id: String

    /** Execution priority. Lower number = earlier execution. */
    val priority: Int

    /** Ticks between executions. Must be > 0. */
    val intervalTicks: Int

    /** Whether the task is registered and allowed to run. */
    val enabled: Boolean

    /** Whether the task's phase condition is met (e.g., RESOLVING). */
    val isActive: Boolean

    /**
     * Check if this task should run on the given tick.
     *
     * First run always triggers (lastRunTick < 0), then respects interval.
     * Both `enabled` and `isActive` must be true.
     *
     * @param tick current tick
     * @param lastRunTick tick when this task last ran (-1 = never)
     */
    fun shouldRun(tick: Int, lastRunTick: Int): Boolean =
        enabled && isActive && (lastRunTick < 0 || (tick - lastRunTick) >= intervalTicks)

    /**
     * Execute the task on the given tick.
     *
     * Receives current state, returns transformed state.
     * Tasks should be pure functions: read state, return new state.
     *
     * Default: no-op (returns state unchanged).
     * Override for custom logic (e.g., CombatEngine.tick(), repair droid regen).
     *
     * @param tick current tick
     * @param state current system state
     * @return transformed state (may be same reference if no changes)
     */
    fun onTick(tick: Int, state: Any): Any = state
}
