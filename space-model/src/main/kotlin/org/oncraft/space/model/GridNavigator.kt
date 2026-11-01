package org.oncraft.space.model

import org.oncraft.entity.model.Coordinates
import kotlin.math.sqrt

object GridNavigator {

    fun distance(from: Coordinates, to: Coordinates): Double {
        val dx = (to.x - from.x).toDouble()
        val dy = (to.y - from.y).toDouble()
        return sqrt(dx * dx + dy * dy)
    }

    fun direction(from: Coordinates, to: Coordinates): Pair<Double, Double> {
        val dist = distance(from, to)
        if (dist == 0.0) return 0.0 to 0.0
        val dx = (to.x - from.x) / dist
        val dy = (to.y - from.y) / dist
        return dx to dy
    }

    fun isWithinRadius(center: Coordinates, radius: Int, point: Coordinates): Boolean {
        return distance(center, point) <= radius
    }

    fun clamp(coords: Coordinates, width: Int, height: Int): Coordinates =
        Coordinates(
            x = coords.x.coerceIn(0, width - 1),
            y = coords.y.coerceIn(0, height - 1)
        )
}
