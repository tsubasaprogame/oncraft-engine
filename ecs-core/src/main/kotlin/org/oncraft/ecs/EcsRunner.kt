package org.oncraft.ecs

/** Summary of one [EcsRunner.step]. */
data class EcsStepResult(
    val tick: Long,
    val systemsRun: Int,
    val appliedCommands: Int,
)

/**
 * Runs an [EcsSchedule] against one [EcsWorld].
 *
 * All systems execute sequentially on the calling thread in registration order.
 * Structural commands queued by systems are applied once, after every system
 * for the tick has returned. This is the single deferred boundary:
 * `systems -> world.flush(commands)`.
 *
 * If a system throws, the remaining systems are skipped and the command buffer
 * is not flushed; already queued commands stay pending for the caller to
 * inspect, flush or [EcsCommands.clear]. Nothing is rolled back.
 */
class EcsRunner(
    val world: EcsWorld,
    val schedule: EcsSchedule,
    val commands: EcsCommands = EcsCommands(world),
) {
    init {
        if (commands.world !== world) {
            throw EcsException(
                EcsErrorCode.INVALID_COMMAND,
                "EcsRunner command buffer belongs to a different EcsWorld",
            )
        }
    }

    /**
     * Runs every registered system with [tick] and flushes commands afterwards.
     *
     * @return stable summary with the tick, system count and applied command
     *   count.
     */
    fun step(tick: Long): EcsStepResult {
        schedule.freeze()
        val systems = schedule.systems()
        val frame = EcsFrame(world, commands, tick)
        for (system in systems) {
            system.action(frame)
        }
        val applied = world.flush(commands)
        return EcsStepResult(
            tick = tick,
            systemsRun = systems.size,
            appliedCommands = applied,
        )
    }

    /** Applies pending commands immediately, without running systems. */
    fun flush(): Int = world.flush(commands)

    /** World stats plus this runner's registered system ids. */
    fun stats(): EcsWorldStats =
        world.stats(schedule.systems().map { it.id })
}
