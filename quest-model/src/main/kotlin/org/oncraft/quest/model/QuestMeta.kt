package org.oncraft.quest.model

import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Метаданные квеста — БЕЗ тел локаций.
 * Для быстрого индексирования в GUI.
 */
data class QuestMeta(
    @JsonProperty("id") val id: String,
    @JsonProperty("fileName") val fileName: String,
    @JsonProperty("title") val title: String,
    @JsonProperty("factionId") val factionId: String? = null,
    @JsonProperty("version") val version: String = "1.0",
    @JsonProperty("triggers") val triggers: List<QuestTrigger> = emptyList()
)
