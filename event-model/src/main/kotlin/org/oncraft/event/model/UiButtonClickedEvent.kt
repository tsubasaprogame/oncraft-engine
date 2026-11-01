package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * TD-21: игрок нажал кнопку UI.
 * Для LLM-директора и аналитики действий.
 */
data class UiButtonClickedEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("playerId") val playerId: String,
    @JsonProperty("screen") val screen: String,
    @JsonProperty("buttonId") val buttonId: String,
) : GameEvent
