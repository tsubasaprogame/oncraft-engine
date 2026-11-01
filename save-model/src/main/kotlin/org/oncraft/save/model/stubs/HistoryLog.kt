package org.oncraft.save.model.stubs

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * История прохождения. Заглушка — будет использоваться
 * для логов, replays, аналитики.
 */
data class HistoryEntry @JsonCreator constructor(
    @JsonProperty("timestamp") val timestamp: Long,
    @JsonProperty("type") val type: String,
    @JsonProperty("data") val data: Map<String, String> = emptyMap()
)

data class HistoryLog @JsonCreator constructor(
    @JsonProperty("entries") val entries: List<HistoryEntry> = emptyList(),
    @JsonProperty("playthroughStartedAt") val playthroughStartedAt: Long = 0
)
