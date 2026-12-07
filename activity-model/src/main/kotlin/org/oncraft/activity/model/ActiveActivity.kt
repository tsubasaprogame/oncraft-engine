package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class ActiveActivity @JsonCreator constructor(
    @JsonProperty("activityId") val activityId: String,
    @JsonProperty("currentStepId") val currentStepId: String,
    @JsonProperty("progress") val progress: Int = 0,
    @JsonProperty("startedAtTick") val startedAtTick: Long = 0L,
    @JsonProperty("registryVersion") val registryVersion: Int = 1,
    @JsonProperty("tracked") val tracked: Boolean = false,
    @JsonProperty("readyToTurnIn") val readyToTurnIn: Boolean = false,
    @JsonProperty("questStats") val questStats: Map<String, Int> = emptyMap(),
    @JsonProperty("questMode") val questMode: String? = null,
    @JsonProperty("botStats") val botStats: Map<String, Map<String, Int>> = emptyMap(),
    @JsonProperty("noSleepNights") val noSleepNights: Int = 0,
    @JsonProperty("canDoEvening") val canDoEvening: Boolean = true,
    @JsonProperty("lastMessage") val lastMessage: String? = null,
    @JsonProperty("chatLog") val chatLog: List<ChatMessage> = emptyList(),
    @JsonProperty("botActionsLog", access = JsonProperty.Access.READ_ONLY)
    val legacyBotActionsLog: List<String> = emptyList(),
    @JsonProperty("usedSocialPhrases") val usedSocialPhrases: Set<String> = emptySet(),
    @JsonProperty("visitedCounts") val visitedCounts: Map<String, Int> = emptyMap(),
    @JsonProperty("stringStats") val stringStats: Map<String, String> = emptyMap(),
    @JsonProperty("stage") val stage: QuestStage = QuestStage.FRESH,
    @JsonProperty("stageChangedAtTick") val stageChangedAtTick: Long = 0L,
    @JsonProperty("currentStepStartedAtTick") val currentStepStartedAtTick: Long? = null,
) {
    init {
        require(activityId.isNotBlank()) { "ActiveActivity.activityId must not be blank" }
        require(currentStepId.isNotBlank()) { "ActiveActivity.currentStepId must not be blank" }
        require(progress >= 0) { "ActiveActivity.progress must be >= 0" }
    }
    fun visitCount(stepId: String): Int = visitedCounts[stepId] ?: 0
    fun withVisit(stepId: String): ActiveActivity =
        copy(visitedCounts = visitedCounts + (stepId to (visitCount(stepId) + 1)))
    fun stringStat(key: String): String? = stringStats[key]
    fun withStringStat(key: String, value: String): ActiveActivity =
        if (value.isEmpty()) copy(stringStats = stringStats - key)
        else copy(stringStats = stringStats + (key to value))
}
