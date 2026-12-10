package org.oncraft.runtime.mode

import org.oncraft.engine.EngineContext
import org.oncraft.engine.EnginePlugin
import org.oncraft.engine.Phase
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.event.model.EventBus

/**
 * Optional engine wiring for [ModeHost].
 *
 * [install] creates one host, applies [configure] (register modes, add systems,
 * activate the initial mode) and publishes the host as a typed service. Exactly
 * one [Phase.Simulation] system with id `<id>.simulation` calls
 * `host.step(frame.tick)`. There are no hidden threads, timers or global mode
 * registries.
 *
 * The plugin owns its [EventBus] instance by default, so two applications do not
 * share mode subscribers. Pass a host-owned bus explicitly when the application
 * already has one.
 *
 * ```kotlin
 * val plugin = ModeRuntimePlugin {
 *     register(RuntimeModeConfig(RuntimeModeId("SHOOTER")), activate = true) { mode ->
 *         mode.addSystem("movement") { frame -> /* ... */ }
 *     }
 *     register(RuntimeModeConfig(
 *         id = RuntimeModeId("POCKET_WORLD"),
 *         backgroundTickEveryTicks = 10,
 *         renderPolicy = RenderPolicy.HEADLESS,
 *     ))
 * }
 *
 * val app = EngineApp.builder().addPlugin(plugin).build()
 * val host = app.service<ModeHost>()
 * ```
 */
class ModeRuntimePlugin(
    override val id: String = DEFAULT_ID,
    private val simulationOrder: Int = 0,
    private val eventBus: EventBus = InMemoryEventBus(),
    private val configure: ModeHost.() -> Unit = {},
) : EnginePlugin {

    override val version: String get() = "0.1.0"

    override val description: String
        get() = "Scoped runtime modes with per-mode ECS, events and render gating"

    override val features: Set<String> get() = setOf("runtime", "modes", "ecs")

    /** Id of the engine system registered for this plugin. */
    val simulationSystemId: String get() = "$id.$SIMULATION_SYSTEM_SUFFIX"

    override fun install(context: EngineContext) {
        val host = ModeHost(eventBus)
        host.configure()
        context.provide(host)
        context.addSystem(Phase.Simulation, simulationOrder, simulationSystemId) { frame ->
            host.step(frame.tick)
        }
    }

    companion object {
        const val DEFAULT_ID: String = "oncraft.mode-runtime"
        const val SIMULATION_SYSTEM_SUFFIX: String = "simulation"
    }
}
