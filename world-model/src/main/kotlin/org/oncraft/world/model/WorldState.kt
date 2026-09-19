package org.oncraft.world.model

import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.entity.model.Coordinates

/**
 * Состояние мира: все системы с их тирами.
 */
data class WorldState(
    @JsonProperty("currentTick") val currentTick: Long,
    @JsonProperty("currentSystemId") val currentSystemId: String,
    @JsonProperty("playerCoordinates") val playerCoordinates: Coordinates,
    @JsonProperty("systems") val systems: Map<String, SystemSnapshot> = emptyMap()
) {
    fun nearSystem(): SystemSnapshot? =
        systems[currentSystemId]?.takeIf { it.tier == WorldTier.NEAR }

    fun snapshotOf(systemId: String): SystemSnapshot? = systems[systemId]

    fun withSnapshot(snapshot: SystemSnapshot): WorldState =
        copy(systems = systems + (snapshot.systemId to snapshot))
}
