package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Публикуется, когда кража раскрыта (>= requiredWitnesses свидетелей).
 *
 * Симметрично CaughtLyingEvent. Отдельный тип — потому что
 * consequences могут отличаться (репутация, финалы, флаги).
 *
 * @param actorId    кто украл
 * @param targetId   у кого украл
 * @param systemId   система
 * @param atTick     игровой тик
 * @param witnesses  id тех, кто поймал
 */
data class CaughtStealingEvent(
    @JsonProperty("eventId")   override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("actorId")   val actorId: String,
    @JsonProperty("targetId")  val targetId: String?,
    @JsonProperty("systemId")  val systemId: String?,
    @JsonProperty("atTick")    val atTick: Long,
    @JsonProperty("witnesses") val witnesses: List<String>
) : GameEvent
