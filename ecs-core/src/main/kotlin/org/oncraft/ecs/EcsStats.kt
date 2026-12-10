package org.oncraft.ecs

/**
 * Per-component-key row of [EcsWorldStats].
 *
 * [key] is the stable [ComponentKey.name] (binary class name plus optional
 * `#qualifier`).
 */
data class EcsComponentCount(
    val key: String,
    val count: Int,
)

/**
 * Deterministic diagnostics snapshot.
 *
 * [componentCounts] is sorted by component key name and only contains keys with
 * at least one component. [registeredSystems] preserves schedule registration
 * order. [toText] is stable for equal snapshots.
 */
data class EcsWorldStats(
    val aliveEntities: Int,
    val componentCounts: List<EcsComponentCount>,
    val registeredSystems: List<String>,
) {
    /** Multi-line log-friendly representation; no timestamps or identities. */
    fun toText(): String = buildString {
        appendLine("alive entities: $aliveEntities")
        appendLine("components: ${componentCounts.size}")
        for (entry in componentCounts) {
            appendLine("  ${entry.key}: ${entry.count}")
        }
        appendLine("systems: ${registeredSystems.size}")
        for (id in registeredSystems) {
            appendLine("  $id")
        }
    }.trimEnd()
}
