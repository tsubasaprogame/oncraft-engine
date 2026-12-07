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
    @JsonProperty("image") val image: AssetRef? = null,
    /**
     * Визуальный радиус звезды в единицах карты для рендера. Не задан —
     * клиент берёт долю от меньшей стороны карты. На правила не влияет.
     */
    @JsonProperty("starRadius") val starRadius: Double? = null
) {
    init {
        require(id.isNotBlank()) { "systemId must not be blank" }
        require(width > 0) { "width must be > 0" }
        require(height > 0) { "height must be > 0" }
        require(starRadius == null || starRadius > 0.0) { "starRadius must be > 0" }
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

    /**
     * TD-79b: facilities объекта (планета/луна) по его id.
     * Станции (StationLocation) не имеют facilities — пустой список.
     */
    fun facilitiesOf(objectId: String): List<Facility> {
        findPlanet(objectId)?.let { return it.facilities }
        findMoon(objectId)?.let { return it.facilities }
        return emptyList()
    }

    /**
     * TD-79b: есть ли у объекта ангар.
     * Правило: станция — космопорт по определению; у планеты/луны —
     * если есть facility типа SPACEPORT.
     */
    fun hasHangar(objectId: String): Boolean {
        if (stations.any { it.stationId == objectId }) return true
        return facilitiesOf(objectId).any { it.type == FacilityType.SPACEPORT }
    }

    /**
     * TD-79b: все объекты системы, у которых есть ангар.
     * = станции (по определению) + планеты/луны со SPACEPORT.
     */
    fun hangarObjectIds(): List<String> =
        stations.map { it.stationId } +
            allObjects().map { it.id }.filter { facilitiesOf(it).any { f -> f.type == FacilityType.SPACEPORT } }

    /**
     * TD-79b: все небесные объекты системы (планеты + их луны).
     */
    fun allObjects(): List<CelestialBody> =
        planets + planets.flatMap { it.moons }

    /**
     * TD-81 (Фикс 2): период орбиты объекта в тиках (планета/луна).
     * null — станция или отсутствие орбиты (статичный/неизвестный).
     */
    fun periodOf(objectId: String): Long? {
        findPlanet(objectId)?.let { return it.orbit?.periodTicks }
        findMoon(objectId)?.let { return it.orbit?.periodTicks }
        return null
    }

    /**
     * TD-79b: позиция объекта на данный tick (планета/луна). null — не найден.
     */
    fun positionOf(objectId: String, tick: Long): org.oncraft.entity.model.Coordinates? {
        findPlanet(objectId)?.let {
            val (x, y) = it.positionAtFloat(tick)
            return org.oncraft.entity.model.Coordinates(x.toInt(), y.toInt())
        }
        for (p in planets) {
            val moon = p.moons.find { it.id == objectId }
            if (moon != null) {
                val (x, y) = p.positionOfMoonFloat(moon, tick)
                return org.oncraft.entity.model.Coordinates(x.toInt(), y.toInt())
            }
        }
        // Станция (статична или с орбитой).
        findStation(objectId)?.let {
            val (x, y) = it.positionAtFloat(tick)
            return org.oncraft.entity.model.Coordinates(x.toInt(), y.toInt())
        }
        return null
    }
}
