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
    @JsonProperty("factionId") val factionId: String? = null,
    @JsonProperty("flags") val flags: Set<NpcFlag> = emptySet(),
    @JsonProperty("lastAttackTick") val lastAttackTick: Long? = null,
    @JsonProperty("lastInteractionTick") val lastInteractionTick: Long? = null,
    @JsonProperty("relations") val relations: Map<String, NpcRelation> = emptyMap(),
    @JsonProperty("factionOpinions") val factionOpinions: Map<String, Int> = emptyMap()
) {
    init {
        require(instanceId.isNotBlank()) { "instanceId must not be blank" }
        require(blueprintId.isNotBlank()) { "blueprintId must not be blank" }
    }

    @get:JsonIgnore
    val isAlive: Boolean get() = state == InstanceState.ALIVE

    @get:JsonIgnore
    val isDead: Boolean get() = state == InstanceState.DEAD

    fun hasFlag(flag: NpcFlag): Boolean = flag in flags
    fun withFlag(flag: NpcFlag): PersistentInstance = copy(flags = flags + flag)
    fun withoutFlag(flag: NpcFlag): PersistentInstance = copy(flags = flags - flag)
    fun withLastAttack(tick: Long): PersistentInstance =
        copy(lastAttackTick = tick, flags = flags + NpcFlag.PlayerAttacked)
    fun withLastInteraction(tick: Long): PersistentInstance =
        copy(lastInteractionTick = tick, flags = flags + NpcFlag.PlayerMet)

    /** Returns this NPC's directed personal relation toward a stable actor ID. */
    fun relationFor(targetId: String): NpcRelation =
        relations[targetId] ?: NpcRelation(targetId = targetId)

    fun withRelation(relation: NpcRelation): PersistentInstance =
        copy(relations = relations + (relation.targetId to relation))

    fun adjustReputation(targetId: String, delta: Int): PersistentInstance =
        withRelation(relationFor(targetId).adjusted(delta))

    /**
     * Итоговое мнение NPC об игроке.
     * Формула: factionRep * 0.6 + personalRep * 0.4, см. 3.17.
     */
    fun effectiveOpinion(targetId: String, factionReputation: Int): Int {
        val personal = relationFor(targetId).reputation
        return (factionReputation * 0.6 + personal * 0.4).toInt()
    }

    fun withLocation(newLocation: InstanceLocation): PersistentInstance =
        copy(location = newLocation)

    fun withState(newState: InstanceState): PersistentInstance =
        copy(state = newState)

    fun withTick(tick: Long): PersistentInstance =
        copy(lastSimulatedTick = tick)
}
