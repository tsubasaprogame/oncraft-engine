package org.oncraft.destruction.jolt

import org.oncraft.destruction.AssemblyId
import org.oncraft.destruction.PartId
import org.oncraft.destruction.Vector3
import org.oncraft.physics.jolt.BodyId
import org.oncraft.physics.jolt.Quat
import org.oncraft.physics.jolt.Vec3
import java.util.Locale

/** Proxy transform for one part. No renderer contract is changed by this type. */
data class PartVisualSnapshot(
    val partId: PartId,
    val body: BodyId,
    val position: Vec3,
    val rotation: Quat,
    val health: Float,
    val maxHealth: Float,
    val detached: Boolean,
    /** Accumulated plastic deformation proxy from the pure core model. */
    val deformation: Vector3,
    /**
     * Arbitrary visual proxy derived from the deformation ratio. It is not a mesh deformation:
     * clients may scale the part model by this vector.
     */
    val proxyScale: Vec3,
    /** Arbitrary visual offset in metres; clients may translate the part model by it. */
    val proxyOffset: Vec3,
)

/** Immutable snapshot of every body and proxy transform in a [BreakableAssembly]. */
data class AssemblyVisualSnapshot(
    val assemblyId: AssemblyId,
    val destroyed: Boolean,
    val constraintCount: Int,
    val parts: List<PartVisualSnapshot>,
) {
    fun toText(): String = buildString {
        append("assembly=").append(assemblyId.name)
        append(" destroyed=").append(destroyed)
        append(" constraints=").append(constraintCount)
        for (part in parts) {
            append('\n')
            append("part=").append(part.partId.name)
            append(" body=").append(part.body.index).append('/').append(part.body.generation)
            append(" pos=(")
            append(number(part.position.x)).append(',')
            append(number(part.position.y)).append(',')
            append(number(part.position.z)).append(')')
            append(" rot=(")
            append(number(part.rotation.x)).append(',')
            append(number(part.rotation.y)).append(',')
            append(number(part.rotation.z)).append(',')
            append(number(part.rotation.w)).append(')')
            append(" health=").append(number(part.health)).append('/').append(number(part.maxHealth))
            append(" detached=").append(part.detached)
            append(" deform=(")
            append(number(part.deformation.x)).append(',')
            append(number(part.deformation.y)).append(',')
            append(number(part.deformation.z)).append(')')
            append(" scale=(")
            append(number(part.proxyScale.x)).append(',')
            append(number(part.proxyScale.y)).append(',')
            append(number(part.proxyScale.z)).append(')')
        }
    }

    private fun number(value: Float): String = String.format(Locale.ROOT, "%.4f", value)
}
