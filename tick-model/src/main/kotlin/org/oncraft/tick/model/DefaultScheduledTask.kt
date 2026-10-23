package org.oncraft.tick.model

/**
 * Default implementation of ScheduledTask for simple periodic tasks.
 *
 * Use this when a task doesn't need custom onTick logic — it will be a no-op.
 * For custom logic, implement ScheduledTask directly (see CombatTickTask, RepairDroidTask).
 *
 * Immutable — use `copy()` to create new instances.
 */
data class DefaultScheduledTask(
    override val id: String,
    override val priority: Int = 100,
    override val intervalTicks: Int,
    override val enabled: Boolean = true,
    override val isActive: Boolean = true,
) : ScheduledTask {

    init {
        require(id.isNotBlank()) { "id must not be blank, got '$id'" }
        require(intervalTicks > 0) { "intervalTicks must be > 0, got $intervalTicks" }
    }
}
