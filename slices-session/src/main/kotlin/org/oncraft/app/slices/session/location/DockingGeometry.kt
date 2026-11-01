package org.oncraft.app.slices.session.location

import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.StarSystem
import kotlin.math.sqrt

/** Shared, synchronous docking-zone rules for the player and NPCs. */
object DockingGeometry {
    const val DEFAULT_HANGAR_RADIUS = 50.0
    const val APPROACH_FRACTION = 0.6

    private data class Target(val x: Float, val y: Float, val radius: Double)

    fun contains(
        map: StarSystem,
        tick: Long,
        targetId: String,
        shipPosition: Pair<Float, Float>,
    ): Boolean {
        val target = target(map, tick, targetId) ?: return false
        val dx = (target.x - shipPosition.first).toDouble()
        val dy = (target.y - shipPosition.second).toDouble()
        return sqrt(dx * dx + dy * dy) <= target.radius
    }

    fun nearestApproach(
        map: StarSystem,
        tick: Long,
        targetId: String,
        shipPosition: Pair<Float, Float>,
    ): Coordinates? {
        val target = target(map, tick, targetId) ?: return null
        if (contains(map, tick, targetId, shipPosition)) {
            return Coordinates(shipPosition.first.toInt(), shipPosition.second.toInt())
        }
        val dx = shipPosition.first - target.x
        val dy = shipPosition.second - target.y
        val distance = sqrt((dx * dx + dy * dy).toDouble())
        val scale = (target.radius * APPROACH_FRACTION / distance).toFloat()
        return Coordinates(
            (target.x + dx * scale).toInt(),
            (target.y + dy * scale).toInt(),
        )
    }

    private fun target(map: StarSystem, tick: Long, targetId: String): Target? {
        map.findPlanet(targetId)?.let { planet ->
            val (x, y) = planet.positionAtFloat(tick)
            val radius = (planet.radius * 0.52f + 2f).coerceAtLeast(8f).toDouble()
            return Target(x, y, radius)
        }
        map.planets.forEach { planet ->
            planet.findMoon(targetId)?.let { moon ->
                val (x, y) = planet.positionOfMoonFloat(moon, tick)
                val radius = (moon.radius * 1.2f + 2f).coerceAtLeast(5f).toDouble()
                return Target(x, y, radius)
            }
        }
        map.findStation(targetId)?.let { station ->
            val (x, y) = station.positionAtFloat(tick)
            return Target(x, y, DEFAULT_HANGAR_RADIUS)
        }
        return null
    }
}
