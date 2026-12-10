package org.oncraft.dialogue.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo

/**
 * Как диалог привязывается к миру.
 * 10 подтипов: 5 базовых + 5 универсальных.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "kind")
@JsonSubTypes(
    JsonSubTypes.Type(value = DialogueTrigger.Npc::class, name = "npc"),
    JsonSubTypes.Type(value = DialogueTrigger.Facility::class, name = "facility"),
    JsonSubTypes.Type(value = DialogueTrigger.ShipBlueprint::class, name = "ship_blueprint"),
    JsonSubTypes.Type(value = DialogueTrigger.ShipInstance::class, name = "ship_instance"),
    JsonSubTypes.Type(value = DialogueTrigger.System::class, name = "system"),
    JsonSubTypes.Type(value = DialogueTrigger.Event::class, name = "event"),
    JsonSubTypes.Type(value = DialogueTrigger.ShipInRange::class, name = "ship_in_range"),
    JsonSubTypes.Type(value = DialogueTrigger.ScannerResult::class, name = "scanner_result"),
    JsonSubTypes.Type(value = DialogueTrigger.Condition::class, name = "condition"),
    JsonSubTypes.Type(value = DialogueTrigger.Manual::class, name = "manual")
)
sealed interface DialogueTrigger {
    data class Npc @JsonCreator constructor(
        @JsonProperty("npcId") val npcId: String
    ) : DialogueTrigger

    data class Facility @JsonCreator constructor(
        @JsonProperty("facilityId") val facilityId: String
    ) : DialogueTrigger

    data class ShipBlueprint @JsonCreator constructor(
        @JsonProperty("blueprintId") val blueprintId: String
    ) : DialogueTrigger

    data class ShipInstance @JsonCreator constructor(
        @JsonProperty("shipId") val shipId: String
    ) : DialogueTrigger

    data class System @JsonCreator constructor(
        @JsonProperty("systemId") val systemId: String
    ) : DialogueTrigger

    /**
     * Событие мира (прыжок, посадка, добавление предмета и т.д.).
     */
    data class Event @JsonCreator constructor(
        @JsonProperty("eventType") val eventType: String,
        @JsonProperty("conditions") val conditions: List<DialogueCondition> = emptyList()
    ) : DialogueTrigger

    /**
     * Корабль определённого blueprint в радиусе.
     */
    data class ShipInRange @JsonCreator constructor(
        @JsonProperty("blueprintId") val blueprintId: String = "",
        @JsonProperty("rangeUnits") val rangeUnits: Double = 100.0
    ) : DialogueTrigger

    /**
     * Результат сканера.
     */
    data class ScannerResult @JsonCreator constructor(
        @JsonProperty("targetType") val targetType: String,
        @JsonProperty("targetId") val targetId: String = ""
    ) : DialogueTrigger

    /**
     * Произвольное условие-формула.
     */
    data class Condition @JsonCreator constructor(
        @JsonProperty("expression") val expression: String
    ) : DialogueTrigger

    /**
     * Ручной запуск через CLI/API.
     */
    data class Manual @JsonCreator constructor(
        @JsonProperty("id") val id: String = ""
    ) : DialogueTrigger
}
