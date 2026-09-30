package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * TD-21.6-d: публикуется PlayerEngine.restore() при любом изменении
 * PlayerState. UI подписывается и триггерит recomposition, чтобы
 * Compose видел свежий PlayerState без ручных playerRefresh++.
 */
data class PlayerStateChangedEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("playerId") val playerId: String,
) : GameEvent
