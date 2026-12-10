package org.oncraft.ecs

import org.oncraft.engine.EngineContext
import org.oncraft.engine.EnginePlugin
import org.oncraft.engine.Phase

/**
 * Engine plugin that owns one [EcsWorld] and one [EcsSchedule].
 *
 * [install] provides the world and runner as typed services and registers a
 * single [Phase.Simulation] system at [simulationOrder]. That system runs the
 * ECS schedule for the frame tick and flushes the command buffer at the end of
 * the ECS step.
 *
 * The plugin holds no mutable global state: every [EcsPlugin] instance owns a
 * fresh world, schedule and command buffer. Systems are configured during
 * construction (or during plugin install) and the schedule freezes on the
 * first step.
 *
 * ```kotlin
 * val plugin = EcsPlugin(simulationOrder = 10) {
 *     add("movement") { frame ->
 *         frame.world.forEach(setOf(ComponentKey.of<Position>())) { entity ->
 *             // read and mutate components directly
 *         }
 *     }
 * }
 * ```
 */
class EcsPlugin(
    override val id: String = DEFAULT_ID,
    private val simulationOrder: Int = 0,
    private val configure: EcsSchedule.() -> Unit = {},
) : EnginePlugin {

    override val version: String get() = "0.1.0"

    override val description: String
        get() = "Deterministic ECS world, systems and deferred command boundary"

    override val features: Set<String> get() = setOf("ecs")

    /** Id of the engine system registered for this plugin. */
    val simulationSystemId: String get() = "$id.$SIMULATION_SYSTEM_SUFFIX"

    override fun install(context: EngineContext) {
        val world = EcsWorld()
        val schedule = EcsSchedule()
        schedule.configure()
        val runner = EcsRunner(world, schedule)

        context.provide(world)
        context.provide(runner)
        context.addSystem(Phase.Simulation, simulationOrder, simulationSystemId) { frame ->
            runner.step(frame.tick)
        }
    }

    companion object {
        const val DEFAULT_ID: String = "oncraft.ecs"
        const val SIMULATION_SYSTEM_SUFFIX: String = "simulation"
    }
}
