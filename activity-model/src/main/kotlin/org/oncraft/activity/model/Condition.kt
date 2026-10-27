package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * TD-21: условие завершения Step.
 *
 * Все поля опциональны — используются в зависимости от type.
 * Jackson: data class + enum (правило проекта).
 */
data class Condition @JsonCreator constructor(
    @JsonProperty("type") val type: ConditionType,
    // TALK_TO
    @JsonProperty("npcId") val npcId: String? = null,
    @JsonProperty("dialogueId") val dialogueId: String? = null,
    // KILL
    @JsonProperty("factionId") val factionId: String? = null,
    @JsonProperty("count") val count: Int = 1,
    // VISIT / DELIVER
    @JsonProperty("systemId") val systemId: String? = null,
    @JsonProperty("planetId") val planetId: String? = null,
    @JsonProperty("facilityId") val facilityId: String? = null,
    // DELIVER
    @JsonProperty("itemId") val itemId: String? = null,
    // WAIT
    @JsonProperty("ticks") val ticks: Long = 0,
    // FLAG_NOT_SET (TD-219)
    @JsonProperty("flag") val flag: String? = null,
    // STEP_VISITED (ACTIVITY Фаза 5): сколько раз игрок входил в шаг.
    @JsonProperty("visitedStepId") val visitedStepId: String? = null,
    @JsonProperty("visitedMin") val visitedMin: Int = 0,
    @JsonProperty("visitedMax") val visitedMax: Int = Int.MAX_VALUE,
    // CHECK_LOCATION (ACTIVITY Фаза 5, TD-237): где игрок должен быть.
    @JsonProperty("locationId") val locationId: String? = null,
) {
    @get:JsonIgnore
    val isChoice: Boolean get() = type == ConditionType.CHOICE

    /**
     * ACTIVITY Фаза 5: попадает ли [count] входов в объявленный диапазон.
     *
     * `visitedMax` по умолчанию `Int.MAX_VALUE`: автор, написавший только
     * `visitedMin`, получает «минимум N раз, дальше без ограничения» —
     * это то, что нужно в 90% случаев («ты уже был здесь»).
     */
    fun visitCountMatches(count: Int): Boolean = count in visitedMin..visitedMax
}
