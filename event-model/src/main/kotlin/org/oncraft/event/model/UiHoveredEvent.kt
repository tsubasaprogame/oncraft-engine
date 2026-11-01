package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * TD-21: игрок навёл курсор на UI-элемент.
 *
 * ВАЖНО: публикуется ТОЛЬКО при смене target (не каждый кадр).
 * dwellMs = сколько мс держится hover на момент смены target.
 * Если target = null — был уход с предыдущего.
 */
data class UiHoveredEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("playerId") val playerId: String,
    @JsonProperty("hoveredId") val hoveredId: String?,
    @JsonProperty("hoveredType") val hoveredType: String?,
    @JsonProperty("dwellMs") val dwellMs: Long = 0,
) : GameEvent
