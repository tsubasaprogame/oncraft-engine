package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class ModuleDestroyedEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("shipId") val shipId: String,
    @JsonProperty("moduleId") val moduleId: String,
    @JsonProperty("slotIndex") val slotIndex: Int,
    /**
     * Момент отрыва — база для детерминированного направления разлёта.
     *
     * Разлёт — это состояние, которое должно совпадать у хоста, гостя
     * и в реплее. Без `tick` каждый рендер рисовал бы мусор по-своему.
     * Дефолт 0 — старые события читаются без миграции.
     */
    @JsonProperty("tick") val tick: Long = 0L,
) : GameEvent
