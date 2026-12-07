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
    @JsonProperty("paused") val paused: Boolean = true,
    @JsonProperty("lootDrops") val lootDrops: List<LootDrop> = emptyList(),
    @JsonProperty("physics") val physics: SystemPhysicsSnapshot = SystemPhysicsSnapshot(),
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

    fun withLootDrop(drop: LootDrop): SystemState =
        copy(lootDrops = lootDrops + drop)

    fun withoutLootDrop(id: String): SystemState =
        copy(lootDrops = lootDrops.filterNot { it.id == id })

    fun updateLootDrop(id: String, transform: (LootDrop) -> LootDrop): SystemState =
        copy(lootDrops = lootDrops.map { if (it.id == id) transform(it) else it })

    fun updateShip(shipId: String, transform: (ShipInSpace) -> ShipInSpace): SystemState {
        val ship = ships[shipId] ?: return this
        return copy(ships = ships + (shipId to transform(ship)))
    }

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
