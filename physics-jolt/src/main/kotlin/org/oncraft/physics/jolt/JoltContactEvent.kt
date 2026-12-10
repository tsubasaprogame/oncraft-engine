package org.oncraft.physics.jolt

/**
 * A begin/end contact pair reported by Jolt for at least one dynamic body.
 *
 * [relativeSpeed] is an additive diagnostic used by the destruction bridge. It is the magnitude
 * of the relative linear velocity of the two bodies captured immediately before the fixed step
 * that produced a [JoltContactType.BEGIN] event, in metres per second. It is an approximation,
 * not Jolt's contact impulse: Jolt 8's public contact manifold does not expose accumulated
 * impulse. The field is `null` for [JoltContactType.END] events.
 */
data class JoltContactEvent(
    val type: JoltContactType,
    val first: BodyId,
    val second: BodyId,
    val relativeSpeed: Float? = null,
) {
    init {
        require(relativeSpeed == null || (relativeSpeed.isFinite() && relativeSpeed >= 0f)) {
            "Contact relative speed must be finite and non-negative when present"
        }
    }
}

enum class JoltContactType {
    BEGIN,
    END,
}
