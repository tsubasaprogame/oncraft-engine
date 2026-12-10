package org.oncraft.navmesh

/**
 * A finite 3D point in navmesh/world space, in metres.
 *
 * The module keeps its own small value type so callers do not have to depend on
 * Recast4j or on the physics module for plain vector math.
 */
data class NavVec3(
    val x: Float,
    val y: Float,
    val z: Float,
) {
    init {
        require(x.isFinite() && y.isFinite() && z.isFinite()) {
            "NavVec3 components must be finite"
        }
    }

    fun toFloatArray(): FloatArray = floatArrayOf(x, y, z)

    fun distanceTo(other: NavVec3): Float {
        val dx = x - other.x
        val dy = y - other.y
        val dz = z - other.z
        return kotlin.math.sqrt(dx * dx + dy * dy + dz * dz)
    }

    companion object {
        fun from(array: FloatArray): NavVec3 {
            require(array.size >= 3) { "A navmesh point needs three components" }
            return NavVec3(array[0], array[1], array[2])
        }
    }
}
