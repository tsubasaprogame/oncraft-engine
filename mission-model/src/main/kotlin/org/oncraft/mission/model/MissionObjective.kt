package org.oncraft.mission.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo

/**
 * Шаг миссии. Каждый objective — конкретное действие игрока.
 *
 * Типы:
 * - VisitSystem: прыгнуть в систему
 * - VisitPlanet: приземлиться на планету
 * - VisitFacility: зайти в заведение
 * - CollectItem: собрать предмет
 * - CompleteQuest: пройти один .qm квест
 * - CompleteQuestChain: пройти цепочку .qm квестов
 */
@JsonTypeInfo(
    use = JsonTypeInfo.Id.NAME,
    include = JsonTypeInfo.As.PROPERTY,
    property = "kind"
)
@JsonSubTypes(
    JsonSubTypes.Type(value = MissionObjective.VisitSystem::class, name = "visit_system"),
    JsonSubTypes.Type(value = MissionObjective.VisitPlanet::class, name = "visit_planet"),
    JsonSubTypes.Type(value = MissionObjective.VisitFacility::class, name = "visit_facility"),
    JsonSubTypes.Type(value = MissionObjective.CollectItem::class, name = "collect_item"),
    JsonSubTypes.Type(value = MissionObjective.CompleteQuest::class, name = "complete_quest"),
    JsonSubTypes.Type(value = MissionObjective.CompleteQuestChain::class, name = "complete_quest_chain")
)
sealed interface MissionObjective {
    val id: String
    val description: String
    val done: Boolean

    fun markDone(): MissionObjective

    data class VisitSystem @JsonCreator constructor(
        @JsonProperty("id") override val id: String,
        @JsonProperty("description") override val description: String,
        @JsonProperty("systemId") val systemId: String,
        @JsonProperty("done") override val done: Boolean = false
    ) : MissionObjective {
        override fun markDone() = copy(done = true)
    }

    data class VisitPlanet @JsonCreator constructor(
        @JsonProperty("id") override val id: String,
        @JsonProperty("description") override val description: String,
        @JsonProperty("planetId") val planetId: String,
        @JsonProperty("done") override val done: Boolean = false
    ) : MissionObjective {
        override fun markDone() = copy(done = true)
    }

    data class VisitFacility @JsonCreator constructor(
        @JsonProperty("id") override val id: String,
        @JsonProperty("description") override val description: String,
        @JsonProperty("facilityId") val facilityId: String,
        @JsonProperty("done") override val done: Boolean = false
    ) : MissionObjective {
        override fun markDone() = copy(done = true)
    }

    data class CollectItem @JsonCreator constructor(
        @JsonProperty("id") override val id: String,
        @JsonProperty("description") override val description: String,
        @JsonProperty("templateId") val templateId: String,
        @JsonProperty("count") val count: Int = 1,
        @JsonProperty("done") override val done: Boolean = false
    ) : MissionObjective {
        override fun markDone() = copy(done = true)
    }

    /**
     * Пройти ОДИН .qm квест.
     * questId — имя файла или id квеста внутри .qm.
     */
    data class CompleteQuest @JsonCreator constructor(
        @JsonProperty("id") override val id: String,
        @JsonProperty("description") override val description: String,
        @JsonProperty("questId") val questId: String,
        @JsonProperty("done") override val done: Boolean = false
    ) : MissionObjective {
        override fun markDone() = copy(done = true)
    }

    /**
     * Пройти ЦЕПОЧКУ .qm квестов.
     * questIds — список файлов в порядке прохождения.
     */
    data class CompleteQuestChain @JsonCreator constructor(
        @JsonProperty("id") override val id: String,
        @JsonProperty("description") override val description: String,
        @JsonProperty("questIds") val questIds: List<String>,
        @JsonProperty("done") override val done: Boolean = false
    ) : MissionObjective {
        init {
            require(id.isNotBlank()) { "id must not be blank" }
            require(description.isNotBlank()) { "description must not be blank" }
            require(questIds.isNotEmpty()) { "questIds must not be empty" }
        }
        override fun markDone(): MissionObjective = copy(done = true)
    }
}
