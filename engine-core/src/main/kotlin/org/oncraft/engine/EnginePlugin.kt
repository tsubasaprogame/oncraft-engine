package org.oncraft.engine

/**
 * A composable unit of engine wiring.
 *
 * A plugin only declares systems and nested plugins; it does not own the outer
 * loop. [install] runs exactly once per [EngineApp] build, before the
 * [Schedule] is frozen.
 */
interface EnginePlugin {
    /** Stable unique identifier used for dependency resolution and diagnostics. */
    val id: String

    /** Plugin ids that must be installed before this plugin. */
    val dependencies: Set<String> get() = emptySet()

    /** Registers this plugin's systems and nested plugins. */
    fun install(context: EngineContext)
}
