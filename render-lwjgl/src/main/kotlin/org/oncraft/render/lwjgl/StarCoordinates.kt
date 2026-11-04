package org.oncraft.render.lwjgl

import org.joml.Vector3f
import kotlin.math.cos
import kotlin.math.sin

object StarCoordinates {
    const val SHELL_RADIUS: Float = 1_800f

    fun direction(raDegrees: Double, decDegrees: Double): Vector3f {
        require(raDegrees.isFinite() && decDegrees.isFinite())
        val ra = Math.toRadians(raDegrees)
        val dec = Math.toRadians(decDegrees)
        val radius = cos(dec)
        return Vector3f(
            (radius * cos(ra)).toFloat(),
            sin(dec).toFloat(),
            (-radius * sin(ra)).toFloat(),
        )
    }

    fun renderDistance(parallaxMas: Double): Float {
        require(parallaxMas.isFinite() && parallaxMas > 0.0)
        val distancePc = 1_000.0 / parallaxMas
        return (500.0 + 1_000.0 * distancePc / (distancePc + 10.0)).toFloat()
    }

    fun apparentPosition(
        direction: Vector3f,
        distance: Float,
        cameraPosition: Vector3f,
        parallaxGain: Float,
        out: Vector3f,
    ): Vector3f {
        require(direction.x.isFinite() && direction.y.isFinite() && direction.z.isFinite())
        require(distance.isFinite() && distance > 0f)
        require(cameraPosition.x.isFinite() && cameraPosition.y.isFinite() && cameraPosition.z.isFinite())
        require(parallaxGain.isFinite())
        return out.set(direction)
            .mul(distance)
            .add(
                cameraPosition.x * -parallaxGain,
                cameraPosition.y * -parallaxGain,
                cameraPosition.z * -parallaxGain,
            )
            .normalize()
            .mul(SHELL_RADIUS)
    }
}
