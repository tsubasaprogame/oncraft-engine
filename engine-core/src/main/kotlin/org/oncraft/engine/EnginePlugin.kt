package org.oncraft.engine

/**
 * Immutable metadata snapshot of a plugin, captured when [EngineApp] is built.
 *
 * [version], [description] and [features] are optional; an existing plugin that
 * only declares [id], [dependencies] and [install] keeps working and produces a
 * descriptor with empty defaults.
 */
data class EnginePluginDescriptor(
    val id: String,
    val version: String = "",
    val description: String = "",
    val features: Set<String> = emptySet(),
    val dependencies: Set<String> = emptySet(),
)

/**
 * A composable unit of engine wiring.
 *
 * A plugin only declares systems, services and nested plugins; it does not own
 * the outer loop. [install] runs exactly once per [EngineApp] build, before the
 * [Schedule] is frozen.
 */
interface EnginePlugin {
    /** Stable unique identifier used for dependency resolution and diagnostics. */
    val id: String

    /** Plugin ids that must be installed before this plugin. */
    val dependencies: Set<String> get() = emptySet()

    /**
     * Optional human-readable version. Free-form so plugins are not forced into
     * a semver dependency; the engine only reports it in diagnostics.
     */
    val version: String get() = ""

    /** Optional one-line description reported by [EngineDiagnostics]. */
    val description: String get() = ""

    /**
     * Optional feature tags for diagnostics and tooling. Tags must not be blank;
     * duplicate tags collapse because the value is a [Set].
     */
    val features: Set<String> get() = emptySet()

    /** Registers this plugin's systems, services and nested plugins. */
    fun install(context: EngineContext)
}

/**
 * Immutable snapshot of this plugin's metadata.
 *
 * Sets are copied so a plugin cannot mutate an already installed descriptor by
 * changing its own backing collection.
 */
val EnginePlugin.descriptor: EnginePluginDescriptor
    get() = EnginePluginDescriptor(
        id = id,
        version = version,
        description = description,
        features = features.toSet(),
        dependencies = dependencies.toSet(),
    )
