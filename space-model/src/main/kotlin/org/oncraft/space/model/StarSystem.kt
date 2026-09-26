package org.oncraft.space.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.core.asset.AssetRef

/**
 * StarSystem — one star system.
 *
 * Merged from grid-model.SystemMap and galaxy-model.StarSystem.
 *
 * Field mapping:
 * - grid SystemMap.systemId -> id
 * - grid SystemMap.width/height -> width/height
 * - grid SystemMap.planets/jumpPoints/stations/asteroidFields -> same names
 * - galaxy StarSystem.name/description/starClass -> same names
 * - galaxy StarSystem.coordinates (galaxy map) -> galaxyCoordinates
 */
data class StarSystem @JsonCreator constructor(
    @JsonProperty("id") val id: String,
    @JsonProperty("name") val name: String = "",
    @JsonProperty("description") val description: String = "",
    @JsonProperty("starClass") val starClass: String = "G",
    @JsonProperty("galaxyCoordinates") val galaxyCoordinates: GalaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
    @JsonProperty("questFile") val questFile: String? = null,
    @JsonProperty("width") val width: Int = 1000,
    @JsonProperty("height") val height: Int = 1000,
    @JsonProperty("planets") val planets: List<Planet> = emptyList(),
    @JsonProperty("jumpPoints") val jumpPoints: List<JumpPoint> = emptyList(),
    @JsonProperty("stations") val stations: List<StationLocation> = emptyList(),
    @JsonProperty("asteroidFields") val asteroidFields: List<AsteroidField> = emptyList(),
    @JsonProperty("image") val image: AssetRef? = null
) {
    init {
        require(id.isNotBlank()) { "systemId must not be blank" }
        require(width > 0) { "width must be > 0" }
        require(height > 0) { "height must be > 0" }
    }

    fun contains(x: Int, y: Int): Boolean =
        x in 0 until width && y in 0 until height

    fun findPlanet(planetId: String): Planet? =
        planets.find { it.id == planetId }

    fun findJumpPoint(targetSystemId: String): JumpPoint? =
        jumpPoints.find { it.targetSystemId == targetSystemId }

    fun findStation(stationId: String): StationLocation? =
        stations.find { it.stationId == stationId }

    fun findMoon(moonId: String): Moon? =
        planets.asSequence().flatMap { it.moons.asSequence() }
            .find { it.id == moonId }

    fun allMoons(): List<Moon> =
        planets.flatMap { it.moons }
}
