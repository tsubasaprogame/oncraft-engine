package org.oncraft.system.state

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.GridNavigator

/**
 * Состояние системы в момент tick.
 *
 * Содержит:
 * - systemId (ссылка на SystemMap из :grid-model)
 * - корабли (map shipId -> ShipInSpace)
 * - номер tick
 */
data class SystemState(
    @JsonProperty("systemId") val systemId: String,
    @JsonProperty("ships") val ships: Map<String, ShipInSpace> = emptyMap(),
    @JsonProperty("tick") val tick: Long = 0,
    @JsonProperty("paused") val paused: Boolean = true
) {
    init {
        require(systemId.isNotBlank()) { "systemId must not be blank" }
    }

    @get:JsonIgnore
    val shipCount: Int get() = ships.size

    @get:JsonIgnore
    val isEmpty: Boolean get() = ships.isEmpty()

    fun findShip(shipId: String): ShipInSpace? = ships[shipId]

    fun shipsByFaction(faction: String): List<ShipInSpace> =
        ships.values.filter { it.faction == faction }

    fun shipsByController(type: ControllerType): List<ShipInSpace> =
        ships.values.filter { it.controller == type }

    fun withShip(shipInSpace: ShipInSpace): SystemState =
        copy(ships = ships + (shipInSpace.shipId to shipInSpace))

    fun withoutShip(shipId: String): SystemState =
        copy(ships = ships - shipId)

    fun advanceTick(): SystemState =
        copy(tick = tick + 1)

    /**
     * Все живые корабли.
     */
    fun aliveShips(): List<ShipInSpace> =
        ships.values.filter { it.isAlive }

    /**
     * Корабли рядом с точкой (для радара, поиска).
     */
    fun shipsNear(coords: Coordinates, radius: Int): List<ShipInSpace> =
        ships.values.filter { ship ->
            GridNavigator.distance(ship.coordinates, coords) <= radius
        }
}
