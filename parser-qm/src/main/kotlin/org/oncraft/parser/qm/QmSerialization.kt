package org.oncraft.parser.qm

import com.fasterxml.jackson.annotation.JsonProperty

/**
 * DTO classes for Jackson deserialization of .qm (Quest Manager) format.
 * These mirror the JSON structure and are mapped to [org.oncraft.quest.model.Quest]
 * via [QmParser] and [org.oncraft.quest.model.mapping.QuestDtoMapper].
 */
data class QmQuestDto(
    @JsonProperty("id") val id: String,
    @JsonProperty("title") val title: String,
    @JsonProperty("version") val version: String = "1.0",
    @JsonProperty("startLocationId") val startLocationId: String,
    @JsonProperty("parameters") val parameters: List<QmParameterDto> = emptyList(),
    @JsonProperty("locations") val locations: Map<String, QmLocationDto>,
    @JsonProperty("actions") val actions: Map<String, String> = emptyMap(),
    @JsonProperty("factionId") val factionId: String? = null
)

data class QmParameterDto(
    @JsonProperty("id") val id: String,
    @JsonProperty("type") val type: String,
    @JsonProperty("initialValue") val initialValue: Any,
    @JsonProperty("critical") val critical: Boolean = false,
    @JsonProperty("minValue") val minValue: Double? = null,
    @JsonProperty("maxValue") val maxValue: Double? = null
)

data class QmLocationDto(
    @JsonProperty("id") val id: String,
    @JsonProperty("title") val title: String,
    @JsonProperty("text") val text: String,
    @JsonProperty("transitions") val transitions: List<QmTransitionDto> = emptyList(),
    @JsonProperty("onEnterActions") val onEnterActions: List<String> = emptyList(),
    @JsonProperty("terminal") val terminal: Boolean = false,
    @JsonProperty("fail") val fail: Boolean = false
)

data class QmTransitionDto(
    @JsonProperty("id") val id: String,
    @JsonProperty("targetLocationId") val targetLocationId: String,
    @JsonProperty("text") val text: String,
    @JsonProperty("conditions") val conditions: List<QmConditionDto> = emptyList(),
    @JsonProperty("actions") val actions: List<String> = emptyList(),
    @JsonProperty("hidden") val hidden: Boolean = false
)

data class QmConditionDto(
    @JsonProperty("expression") val expression: String
)
