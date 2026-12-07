package org.oncraft.system.state

import com.fasterxml.jackson.annotation.JsonProperty
import kotlin.math.sqrt

/**
 * Вектор скорости корабля в пространстве системы.
 * vx, vy — units per tick.
 */
data class Velocity(
    @JsonProperty("vx") val vx: Double = 0.0,
    @JsonProperty("vy") val vy: Double = 0.0
) {
    val magnitude: Double
        get() = sqrt(vx * vx + vy * vy)

    fun isStationary(): Boolean = vx == 0.0 && vy == 0.0

    companion object {
        val ZERO = Velocity(0.0, 0.0)
    }
}
