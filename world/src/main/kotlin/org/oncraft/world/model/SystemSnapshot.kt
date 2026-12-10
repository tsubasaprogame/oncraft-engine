package org.oncraft.world.model

import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.system.state.SystemState

/**
 * Snapshot одной системы в WorldState.
 * Для NEAR/MID хранит полный SystemState.
 * Для FAR/DORMANT — только статистику.
 */
data class SystemSnapshot(
    @JsonProperty("systemId") val systemId: String,
    @JsonProperty("tier") val tier: WorldTier,
    @JsonProperty("state") val state: SystemState? = null,
    @JsonProperty("farStats") val farStats: FarSystemStats? = null,
    @JsonProperty("lastTick") val lastTick: Long = 0L
) {
    init {
        require(systemId.isNotBlank()) { "systemId must not be blank" }
        require(
            when (tier) {
                WorldTier.NEAR, WorldTier.MID -> state != null
                WorldTier.FAR, WorldTier.DORMANT -> farStats != null
            }
        ) { "Snapshot tier $tier requires proper data (state for NEAR/MID, farStats for FAR/DORMANT)" }
    }
}
