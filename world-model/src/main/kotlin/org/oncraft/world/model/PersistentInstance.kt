package org.oncraft.world.model

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.databind.JsonNode

/**
 * Персистентный NPC. Стабильный ID через enter/leave.
 * Хранит только overrides от blueprint (delta).
 */
data class PersistentInstance(
    @JsonProperty("instanceId") val instanceId: String,
    @JsonProperty("blueprintId") val blueprintId: String,
    @JsonProperty("overrides") val overrides: JsonNode? = null,
    @JsonProperty("location") val location: InstanceLocation,
    @JsonProperty("state") val state: InstanceState = InstanceState.ALIVE,
    @JsonProperty("createdAt") val createdAt: Long = 0L,
    @JsonProperty("lastSimulatedTick") val lastSimulatedTick: Long = 0L,
    @JsonProperty("factionId") val factionId: String? = null
) {
    init {
        require(instanceId.isNotBlank()) { "instanceId must not be blank" }
        require(blueprintId.isNotBlank()) { "blueprintId must not be blank" }
    }

    @get:JsonIgnore
    val isAlive: Boolean get() = state == InstanceState.ALIVE

    @get:JsonIgnore
    val isDead: Boolean get() = state == InstanceState.DEAD

    fun withLocation(newLocation: InstanceLocation): PersistentInstance =
        copy(location = newLocation)

    fun withState(newState: InstanceState): PersistentInstance =
        copy(state = newState)

    fun withTick(tick: Long): PersistentInstance =
        copy(lastSimulatedTick = tick)
}
