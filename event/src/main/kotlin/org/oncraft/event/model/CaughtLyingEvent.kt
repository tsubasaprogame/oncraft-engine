package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Публикуется, когда ложь раскрыта (>= requiredWitnesses свидетелей).
 *
 * Отдельно от SocialActionAppliedEvent — подписчики могут слушать
 * только факты раскрытия, не весь поток social-действий.
 *
 * @param actorId    кто соврал
 * @param targetId   кому соврал (может быть null, если цель не зафиксирована)
 * @param systemId   система
 * @param atTick     игровой тик
 * @param witnesses  id тех, кто поймал
 */
data class CaughtLyingEvent(
    @JsonProperty("eventId")   override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("actorId")   val actorId: String,
    @JsonProperty("targetId")  val targetId: String?,
    @JsonProperty("systemId")  val systemId: String?,
    @JsonProperty("atTick")    val atTick: Long,
    @JsonProperty("witnesses") val witnesses: List<String>
) : GameEvent
