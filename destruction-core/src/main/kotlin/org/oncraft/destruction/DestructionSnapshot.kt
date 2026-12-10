package org.oncraft.destruction

import java.util.Locale

/** Immutable state of one part at snapshot time. */
data class PartSnapshot(
    val id: PartId,
    val health: Float,
    val maxHealth: Float,
    val detached: Boolean,
    val deformation: Vector3,
)

/**
 * Immutable, deterministic snapshot of a [DestructionState]. Parts are sorted by [PartId], so
 * [toText] is stable across runs and independent of insertion order.
 */
data class DestructionSnapshot(
    val assemblyId: AssemblyId,
    val destroyed: Boolean,
    val parts: List<PartSnapshot>,
) {
    fun toText(): String = buildString {
        append("assembly=").append(assemblyId.name)
        append(" destroyed=").append(destroyed)
        for (part in parts) {
            append('\n')
            append("part=").append(part.id.name)
            append(" health=").append(formatNumber(part.health))
            append('/').append(formatNumber(part.maxHealth))
            append(" detached=").append(part.detached)
            append(" deformation=(")
            append(formatNumber(part.deformation.x)).append(',')
            append(formatNumber(part.deformation.y)).append(',')
            append(formatNumber(part.deformation.z)).append(')')
        }
    }
}

/** Result of one [DestructionState.applyImpact] call. All lists are in deterministic order. */
data class ImpactResult(
    val target: PartId,
    val totalDamage: Float,
    val damagedParts: List<PartId>,
    val detachedParts: List<PartId>,
    val assemblyDestroyed: Boolean,
) {
    init {
        require(totalDamage.isFinite() && totalDamage >= 0f) {
            "Total damage must be finite and non-negative"
        }
    }
}

internal fun formatNumber(value: Float): String = String.format(Locale.ROOT, "%.4f", value)
