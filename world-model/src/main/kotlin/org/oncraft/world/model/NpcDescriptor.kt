package org.oncraft.world.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * TD-20.7a: облегчённое представление NPC для системы, где игрока нет.
 *
 * ## Зачем отдельный тип
 *
 * `ShipInSpace` — полноценная сущность боя: слоты, энергия, оружие, позиция
 * с точностью до float. Держать его для всех систем галактики бессмысленно:
 * в чужой системе некому стрелять, а память уходит на десятки мегабайт.
 *
 * `NpcDescriptor` хранит только то, что нужно для «грубой» симуляции:
 * где NPC, сколько у него прочности, что в трюме и куда он летит.
 * При входе игрока дескриптор разворачивается обратно в `ShipInSpace`
 * (`LodManager.materialize`).
 *
 * ## Почему строки, а не типы
 *
 * `role` и `goal` — имена enum/класса, а не сами объекты. Дескриптор
 * сериализуется в сейв, и жёсткая связь с иерархией `NpcGoal` (sealed)
 * сломала бы совместимость при добавлении нового типа цели. Имя читается
 * через `NpcGoal.parseName` с фолбэком на `Idle`.
 */
data class NpcDescriptor @JsonCreator constructor(
    @JsonProperty("instanceId") val instanceId: String,
    @JsonProperty("blueprintId") val blueprintId: String,
    @JsonProperty("factionId") val factionId: String? = null,
    /** Имя `NpcRole`: TRADER, PATROL, PIRATE, CIVILIAN, ALLY, RANGER. */
    @JsonProperty("role") val role: String = NpcRole.CIVILIAN.name,
    @JsonProperty("location") val location: InstanceLocation,
    /** Прочность корпуса в процентах: 0..100. В чужой системе абсолютные HP не нужны. */
    @JsonProperty("hullPercent") val hullPercent: Int = 100,
    @JsonProperty("cargo") val cargo: Map<String, Int> = emptyMap(),
    @JsonProperty("credits") val credits: Int = 0,
    /** Имя типа цели: Idle, TravelTo, Pursue, … */
    @JsonProperty("goalName") val goalName: String = "Idle",
    /** Прогресс перелёта между системами: 0..1. Имеет смысл только для `InTransit`. */
    @JsonProperty("transitProgress") val transitProgress: Float = 0f,
) {
    init {
        require(instanceId.isNotBlank()) { "instanceId must not be blank" }
        require(blueprintId.isNotBlank()) { "blueprintId must not be blank" }
    }

    /** Прочность в долях: удобно для формул силы в агрегатном бою. */
    @get:JsonIgnore
    val hullFraction: Float get() = hullPercent.coerceIn(0, 100) / 100f

    @get:JsonIgnore
    val roleValue: NpcRole
        get() = runCatching { NpcRole.valueOf(role) }.getOrDefault(NpcRole.CIVILIAN)

    @get:JsonIgnore
    val isAlive: Boolean get() = hullPercent > 0

    @get:JsonIgnore
    val inTransit: Boolean get() = location is InstanceLocation.InTransit

    @get:JsonIgnore
    val systemId: String?
        get() = when (val l = location) {
            is InstanceLocation.InSystem -> l.systemId
            is InstanceLocation.InHangar -> l.hangar.systemId
            is InstanceLocation.InTransit -> null
            else -> null
        }

    fun withHullPercent(value: Int): NpcDescriptor =
        copy(hullPercent = value.coerceIn(0, 100))

    fun withLocation(newLocation: InstanceLocation): NpcDescriptor =
        copy(location = newLocation)

    fun withTransitProgress(progress: Float): NpcDescriptor =
        copy(transitProgress = progress.coerceIn(0f, 1f))
}
