package org.oncraft.engine

/** One system entry in [EngineDiagnostics]. */
data class EngineSystemInfo(
    val id: String,
    val phase: Phase,
    val order: Int,
    val suspending: Boolean,
)

/**
 * Deterministic, read-only snapshot of an installed [EngineApp].
 *
 * [plugins] is in install order, [systemsByPhase] uses [Phase] declaration
 * order and keeps systems in execution order, and [services] is in provider
 * order. [toText] is a stable, human-readable dump for bootstrap logs; it does
 * not touch a clock, a thread or a global registry.
 */
data class EngineDiagnostics(
    val plugins: List<EnginePluginDescriptor>,
    val systemsByPhase: Map<Phase, List<EngineSystemInfo>>,
    val services: List<String>,
) {
    fun toText(): String = buildString {
        appendLine("EngineApp diagnostics")
        appendLine("plugins: ${plugins.size}")
        for (plugin in plugins) {
            append("  - ").append(plugin.id)
            if (plugin.version.isNotEmpty()) append(" v").append(plugin.version)
            if (plugin.description.isNotEmpty()) append(" - ").append(plugin.description)
            if (plugin.features.isNotEmpty()) {
                append(" [").append(plugin.features.sorted().joinToString(", ")).append(']')
            }
            if (plugin.dependencies.isNotEmpty()) {
                append(" deps: ").append(plugin.dependencies.sorted().joinToString(", "))
            }
            appendLine()
        }
        appendLine("systems:")
        for (phase in Phase.entries) {
            val systems = systemsByPhase[phase].orEmpty()
            append("  ").append(phase.name).append(": ").appendLine(systems.size.toString())
            for (system in systems) {
                append("    - ").append(system.id)
                append(" (order=").append(system.order)
                if (system.suspending) append(", suspend")
                appendLine(")")
            }
        }
        appendLine("services: ${services.size}")
        for (service in services) {
            append("  - ").appendLine(service)
        }
    }.trimEnd()
}
