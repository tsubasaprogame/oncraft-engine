package org.oncraft.grid.model

import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.entity.model.Coordinates

/**
 * Карта одной звёздной системы.
 * Координаты — в единицах (units). Типичная система 1000x1000.
 */
data class SystemMap(
    @JsonProperty("systemId") val systemId: String,
    @JsonProperty("width") val width: Int = 1000,
    @JsonProperty("height") val height: Int = 1000,
    @JsonProperty("planets") val planets: List<PlanetLocation> = emptyList(),
    @JsonProperty("jumpPoints") val jumpPoints: List<JumpPoint> = emptyList(),
    @JsonProperty("stations") val stations: List<StationLocation> = emptyList(),
    @JsonProperty("asteroidFields") val asteroidFields: List<AsteroidField> = emptyList()
) {
    init {
        require(systemId.isNotBlank()) { "systemId must not be blank" }
        require(width > 0) { "width must be > 0" }
        require(height > 0) { "height must be > 0" }
    }

    fun contains(x: Int, y: Int): Boolean =
        x in 0 until width && y in 0 until height

    fun findPlanet(planetId: String): PlanetLocation? =
        planets.find { it.planetId == planetId }

    fun findJumpPoint(targetSystemId: String): JumpPoint? =
        jumpPoints.find { it.targetSystemId == targetSystemId }

    fun findStation(stationId: String): StationLocation? =
        stations.find { it.stationId == stationId }

    fun findMoon(moonId: String): MoonLocation? =
        planets.asSequence().flatMap { it.moons.asSequence() }
            .find { it.moonId == moonId }

    fun allMoons(): List<MoonLocation> =
        planets.flatMap { it.moons }
}
