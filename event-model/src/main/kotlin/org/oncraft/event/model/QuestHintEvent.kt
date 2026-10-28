package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * ACTIVITY Фаза 6: квест просит показать маркер цели на карте системы.
 *
 * ## Зачем событие, а не прямая запись в UI
 *
 * Квестовый слой не знает про экран карты (`LayerRulesTest`). Он публикует
 * намерение «покажи игроку, что делать надо **здесь**», а карта решает,
 * как это нарисовать.
 *
 * ## Почему `systemId` обязателен
 *
 * Маркер в другой системе бесполезен: игрок его не увидит, а карта будет
 * рисовать стрелку в пустоту. Пусть автор ошибается явно — событие просто
 * не покажется, и это заметно.
 *
 * @param questId какая активность просит внимания
 * @param systemId система, где рисовать маркер
 * @param targetId конкретная цель внутри системы (планета, станция), или `null`
 * @param label короткая подпись под маркером
 */
data class QuestHintEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("questId") val questId: String,
    @JsonProperty("systemId") val systemId: String,
    @JsonProperty("targetId") val targetId: String? = null,
    @JsonProperty("label") val label: String = "",
) : GameEvent {

    /** Маркер без цели внутри системы — «лети сюда». */
    @get:JsonIgnore
    val isSystemLevel: Boolean get() = targetId.isNullOrBlank()
}
