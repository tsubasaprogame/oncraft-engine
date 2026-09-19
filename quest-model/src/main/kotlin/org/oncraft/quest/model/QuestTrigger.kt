package org.oncraft.quest.model

import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo

/**
 * Где квест доступен. Аналог DialogueTrigger.
 *
 * - Galaxy: доступен везде
 * - System: только в указанной системе
 * - Planet: только на указанной планете
 * - Facility: только в указанном заведении
 * - Npc: при встрече с NPC
 * - Event: по событию
 * - Condition: по формуле
 * - Manual: ручной запуск (текущее поведение — показывать везде)
 */
@JsonTypeInfo(
    use = JsonTypeInfo.Id.NAME,
    include = JsonTypeInfo.As.PROPERTY,
    property = "kind"
)
@JsonSubTypes(
    JsonSubTypes.Type(value = QuestTrigger.Galaxy::class, name = "galaxy"),
    JsonSubTypes.Type(value = QuestTrigger.System::class, name = "system"),
    JsonSubTypes.Type(value = QuestTrigger.Planet::class, name = "planet"),
    JsonSubTypes.Type(value = QuestTrigger.Facility::class, name = "facility"),
    JsonSubTypes.Type(value = QuestTrigger.Npc::class, name = "npc"),
    JsonSubTypes.Type(value = QuestTrigger.Event::class, name = "event"),
    JsonSubTypes.Type(value = QuestTrigger.Condition::class, name = "condition"),
    JsonSubTypes.Type(value = QuestTrigger.Manual::class, name = "manual")
)
sealed interface QuestTrigger {

    data object Galaxy : QuestTrigger

    data class System(
        @JsonProperty("systemId") val systemId: String
    ) : QuestTrigger

    data class Planet(
        @JsonProperty("planetId") val planetId: String
    ) : QuestTrigger

    data class Facility(
        @JsonProperty("facilityId") val facilityId: String
    ) : QuestTrigger

    data class Npc(
        @JsonProperty("npcId") val npcId: String
    ) : QuestTrigger

    data class Event(
        @JsonProperty("eventType") val eventType: String
    ) : QuestTrigger

    data class Condition(
        @JsonProperty("expression") val expression: String
    ) : QuestTrigger

    data object Manual : QuestTrigger
}

/**
 * Контекст, где сейчас находится игрок.
 * Используется для фильтрации квестов.
 */
data class QuestTriggerContext(
    val systemId: String? = null,
    val planetId: String? = null,
    val facilityId: String? = null,
    val npcId: String? = null
)

/**
 * Проверяет, доступен ли квест в текущем контексте.
 * Manual — всегда доступен (текущее поведение).
 */
fun QuestTrigger.matches(context: QuestTriggerContext): Boolean = when (this) {
    is QuestTrigger.Galaxy -> true
    is QuestTrigger.Manual -> true
    is QuestTrigger.System -> systemId == context.systemId
    is QuestTrigger.Planet -> planetId == context.planetId
    is QuestTrigger.Facility -> facilityId == context.facilityId
    is QuestTrigger.Npc -> npcId == context.npcId
    is QuestTrigger.Event -> false   // events не фильтруются в UI
    is QuestTrigger.Condition -> true // TODO: evaluate formula
}
