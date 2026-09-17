package org.oncraft.parser.qmm

import com.fasterxml.jackson.annotation.JsonProperty

/**
 * DTO classes for Jackson deserialization of .qmm (Quest Manager Modern) format.
 *
 * The .qmm format wraps the quest in a document:
 * { "format": "qmm", "formatVersion": 1, "meta": {...}, "quest": {...} }
 *
 * Quest DTO structure mirrors .qm format but is defined independently
 * to avoid a dependency from :parser-qmm → :parser-qm.
 */
data class QmmQuestDto(
    @JsonProperty("id") val id: String,
    @JsonProperty("title") val title: String,
    @JsonProperty("version") val version: String = "1.0",
    @JsonProperty("startLocationId") val startLocationId: String,
    @JsonProperty("parameters") val parameters: List<QmmParameterDto> = emptyList(),
    @JsonProperty("locations") val locations: Map<String, QmmLocationDto>,
    @JsonProperty("actions") val actions: Map<String, String> = emptyMap()
)

data class QmmParameterDto(
    @JsonProperty("id") val id: String,
    @JsonProperty("type") val type: String,
    @JsonProperty("initialValue") val initialValue: Any,
    @JsonProperty("critical") val critical: Boolean = false,
    @JsonProperty("minValue") val minValue: Double? = null,
    @JsonProperty("maxValue") val maxValue: Double? = null
)

data class QmmLocationDto(
    @JsonProperty("id") val id: String,
    @JsonProperty("title") val title: String,
    @JsonProperty("text") val text: String,
    @JsonProperty("transitions") val transitions: List<QmmTransitionDto> = emptyList(),
    @JsonProperty("onEnterActions") val onEnterActions: List<String> = emptyList(),
    @JsonProperty("terminal") val terminal: Boolean = false,
    @JsonProperty("fail") val fail: Boolean = false
)

data class QmmTransitionDto(
    @JsonProperty("id") val id: String,
    @JsonProperty("targetLocationId") val targetLocationId: String,
    @JsonProperty("text") val text: String,
    @JsonProperty("conditions") val conditions: List<QmmConditionDto> = emptyList(),
    @JsonProperty("actions") val actions: List<String> = emptyList(),
    @JsonProperty("hidden") val hidden: Boolean = false
)

data class QmmConditionDto(
    @JsonProperty("expression") val expression: String
)
