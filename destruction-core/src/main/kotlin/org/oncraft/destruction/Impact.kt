package org.oncraft.destruction

/** Kind of external event that produced an impact. Rules-agnostic. */
enum class DamageType {
    IMPACT,
    COLLISION,
    EXPLOSION,
    FATIGUE,
}

/**
 * One impact delivered to an assembly.
 *
 * [energy] is the abstract damage energy in the caller's unit (Joules in the Jolt bridge).
 * [point] and [normal] are optional assembly-local or world-space hints; the model only uses
 * them for nearest-part resolution and for the direction of the deformation proxy.
 *
 * [normal], when present, is the surface normal at the contact pointing away from the impacted
 * part. The deformation proxy therefore moves inward along `-normal`.
 *
 * Every numeric field is validated: NaN and infinities are rejected at construction time.
 */
data class Impact(
    val energy: Float,
    val type: DamageType = DamageType.IMPACT,
    val point: Vector3? = null,
    val normal: Vector3? = null,
    val impulse: Float? = null,
    val source: String? = null,
) {
    init {
        require(energy.isFinite() && energy >= 0f) {
            "Impact energy must be finite and non-negative"
        }
        require(impulse == null || (impulse.isFinite() && impulse >= 0f)) {
            "Impact impulse must be finite and non-negative when specified"
        }
        require(normal == null || !normal.isZero()) {
            "Impact normal must be non-zero when specified"
        }
        require(source == null || source.isNotBlank()) {
            "Impact source must not be blank when specified"
        }
    }
}
