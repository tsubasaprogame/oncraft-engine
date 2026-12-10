package org.oncraft.world.model

import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Статистика системы в FAR/DORMANT тире.
 * Не содержит отдельных кораблей — только агрегаты.
 */
data class FarSystemStats(
    @JsonProperty("systemId") val systemId: String,
    @JsonProperty("shipCount") val shipCount: Int = 0,
    @JsonProperty("factionPresence") val factionPresence: Map<String, Int> = emptyMap(),
    @JsonProperty("lastSimulatedTick") val lastSimulatedTick: Long = 0L
)
