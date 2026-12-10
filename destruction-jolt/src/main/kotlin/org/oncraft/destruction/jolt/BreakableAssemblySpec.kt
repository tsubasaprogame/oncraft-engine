package org.oncraft.destruction.jolt

import org.oncraft.destruction.PartId
import org.oncraft.physics.jolt.JoltShape
import org.oncraft.physics.jolt.Vec3

/**
 * Shape and optional mass override for one part of a [BreakableAssembly].
 *
 * The part's [org.oncraft.destruction.PartDefinition.position] is the local offset of the body
 * from the assembly origin. Mass resolution order is: this override, then the part definition's
 * mass, then the assembly default.
 */
data class BreakablePartSpec(
    val shape: JoltShape,
    val mass: Float? = null,
) {
    init {
        require(mass == null || (mass.isFinite() && mass > 0f)) {
            "Part mass must be finite and positive when specified"
        }
    }
}

/**
 * Authoring description of a breakable Jolt assembly.
 *
 * Every part in [assembly] must have exactly one [BreakablePartSpec]. All bodies are dynamic.
 * The root part is the chassis and every non-root part is attached to its parent with one fixed
 * constraint whose pivot is the child body's initial world position.
 */
data class BreakableAssemblySpec(
    val assembly: org.oncraft.destruction.AssemblyDefinition,
    val parts: Map<PartId, BreakablePartSpec>,
    val origin: Vec3 = Vec3.ZERO,
    /** Default mass of the root body when neither the spec nor the part definition provides one. */
    val chassisMass: Float = DEFAULT_CHASSIS_MASS,
    /** Default mass of a non-root body when neither the spec nor the part definition provides one. */
    val partMass: Float = DEFAULT_PART_MASS,
    /** Contacts below this converted energy are ignored by [BreakableAssembly.processContacts]. */
    val minimumImpactEnergy: Float = 1f,
    /** Multiplier applied to `0.5 * mass * relativeSpeed^2` in the contact bridge. */
    val impactEnergyScale: Float = 1f,
) {
    init {
        val partIds = assembly.parts.map { it.id }.toSet()
        require(parts.keys == partIds) {
            "Breakable assembly spec must describe every part exactly once: " +
                "missing=${partIds - parts.keys}, extra=${parts.keys - partIds}"
        }
        require(chassisMass.isFinite() && chassisMass > 0f) {
            "chassisMass must be finite and positive"
        }
        require(partMass.isFinite() && partMass > 0f) {
            "partMass must be finite and positive"
        }
        require(minimumImpactEnergy.isFinite() && minimumImpactEnergy >= 0f) {
            "minimumImpactEnergy must be finite and non-negative"
        }
        require(impactEnergyScale.isFinite() && impactEnergyScale >= 0f) {
            "impactEnergyScale must be finite and non-negative"
        }
    }

    fun massFor(part: org.oncraft.destruction.PartDefinition): Float =
        parts.getValue(part.id).mass
            ?: part.mass
            ?: if (part.parentId == null) chassisMass else partMass

    companion object {
        const val DEFAULT_CHASSIS_MASS: Float = 600f
        const val DEFAULT_PART_MASS: Float = 25f
    }
}
