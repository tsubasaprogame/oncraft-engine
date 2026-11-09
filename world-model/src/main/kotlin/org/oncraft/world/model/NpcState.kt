package org.oncraft.world.model

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

data class NpcState(
    @JsonProperty("role") val role: NpcRole = NpcRole.CIVILIAN,
    @JsonProperty("goal") val goal: NpcGoal = NpcGoal.Idle,
    @JsonProperty("cargo") val cargo: Map<String, Int> = emptyMap(),
    @JsonProperty("credits") val credits: Int = 0,
    @JsonProperty("homeObjectId") val homeObjectId: String? = null,
    @JsonProperty("busyUntilTick") val busyUntilTick: Long = 0,
    @JsonProperty("lastWaypointGoal") val lastWaypointGoal: NpcGoal? = null,
    @JsonProperty("phaseStartTick") val phaseStartTick: Long = 0L,
    @JsonProperty("raidTendency") val raidTendency: Float = 0.5f,
    @JsonProperty("isFleeing") val isFleeing: Boolean = false,
    @JsonProperty("reservedBy") val reservedBy: String? = null,
    @JsonProperty("reservationExpiresTick") val reservationExpiresTick: Long? = null,
    @JsonProperty("hullPercent") val hullPercent: Int = 100,
    @JsonProperty("lastX") val lastX: Int? = null,
    @JsonProperty("lastY") val lastY: Int? = null,
    @JsonProperty("profile") val profile: NpcCharacterProfile? = null,
) {
    @get:JsonIgnore var dirty: Boolean = false
        private set
    fun markDirty(): NpcState = apply { dirty = true }
    fun clearDirty(): NpcState = apply { dirty = false }
}
