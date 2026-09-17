package org.oncraft.quest.model

import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo
import com.fasterxml.jackson.annotation.JsonProperty

@JsonTypeInfo(
    use = JsonTypeInfo.Id.NAME,
    include = JsonTypeInfo.As.PROPERTY,
    property = "type"
)
@JsonSubTypes(
    JsonSubTypes.Type(value = ActiveQuestState::class, name = "active"),
    JsonSubTypes.Type(value = CompletedQuestState::class, name = "completed"),
    JsonSubTypes.Type(value = FailedQuestState::class, name = "failed")
)
sealed interface QuestState {
    val questId: String
    val currentLocationId: String
    val parameters: Map<String, Any>
    val visitedLocationIds: Set<String>
}

data class ActiveQuestState constructor(
    @JsonProperty("questId") override val questId: String,
    @JsonProperty("currentLocationId") override val currentLocationId: String,
    @JsonProperty("parameters") override val parameters: Map<String, Any> = emptyMap(),
    @JsonProperty("visitedLocationIds") override val visitedLocationIds: Set<String> = emptySet()
) : QuestState

data class CompletedQuestState constructor(
    @JsonProperty("questId") override val questId: String,
    @JsonProperty("currentLocationId") override val currentLocationId: String,
    @JsonProperty("parameters") override val parameters: Map<String, Any> = emptyMap(),
    @JsonProperty("visitedLocationIds") override val visitedLocationIds: Set<String> = emptySet()
) : QuestState

data class FailedQuestState constructor(
    @JsonProperty("questId") override val questId: String,
    @JsonProperty("currentLocationId") override val currentLocationId: String,
    @JsonProperty("parameters") override val parameters: Map<String, Any> = emptyMap(),
    @JsonProperty("visitedLocationIds") override val visitedLocationIds: Set<String> = emptySet(),
    @JsonProperty("reason") val reason: String = ""
) : QuestState
