package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Публикуется после каждого применения социального действия.
 *
 * Не содержит типов :social-model — только примитивы.
 * Это позволяет :event-model не зависеть от :social-model.
 *
 * @param actorId    кто выполнил
 * @param targetId   на кого (null для target-free, например silent)
 * @param actionId   строковый id действия ("help", "lie", ...)
 * @param systemId   система, где произошло (для witness-reputation)
 * @param atTick     игровой тик
 * @param wasCaught  был ли пойман (свидетелей >= requiredWitnesses)
 * @param caughtFlag имя флага ("caught_lying" / "caught_stealing"), если поймали
 */
data class SocialActionAppliedEvent(
    @JsonProperty("eventId")   override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("actorId")    val actorId: String,
    @JsonProperty("targetId")   val targetId: String?,
    @JsonProperty("actionId")   val actionId: String,
    @JsonProperty("systemId")   val systemId: String?,
    @JsonProperty("atTick")     val atTick: Long,
    @JsonProperty("wasCaught")  val wasCaught: Boolean,
    @JsonProperty("caughtFlag") val caughtFlag: String?
) : GameEvent
