package org.oncraft.dialogue.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "kind")
@JsonSubTypes(
    JsonSubTypes.Type(value = DialogueAction.GiveCredits::class, name = "give_credits"),
    JsonSubTypes.Type(value = DialogueAction.TakeCredits::class, name = "take_credits"),
    JsonSubTypes.Type(value = DialogueAction.GiveItem::class, name = "give_item"),
    JsonSubTypes.Type(value = DialogueAction.TakeItem::class, name = "take_item"),
    JsonSubTypes.Type(value = DialogueAction.AddReputation::class, name = "add_reputation"),
    JsonSubTypes.Type(value = DialogueAction.SetFlag::class, name = "set_flag"),
    JsonSubTypes.Type(value = DialogueAction.StartMission::class, name = "start_mission"),
    JsonSubTypes.Type(value = DialogueAction.CompleteMission::class, name = "complete_mission"),
    JsonSubTypes.Type(value = DialogueAction.FailMission::class, name = "fail_mission"),
    JsonSubTypes.Type(value = DialogueAction.TriggerEvent::class, name = "trigger_event"),
    JsonSubTypes.Type(value = DialogueAction.ModifyShipStat::class, name = "modify_ship_stat"),
    JsonSubTypes.Type(value = DialogueAction.AddSkill::class, name = "add_skill"),
    JsonSubTypes.Type(value = DialogueAction.UnlockSystem::class, name = "unlock_system"),
    JsonSubTypes.Type(value = DialogueAction.StartActivity::class, name = "start_activity"),
    JsonSubTypes.Type(value = DialogueAction.CompleteActivity::class, name = "complete_activity")
)
sealed interface DialogueAction {
    data class GiveCredits @JsonCreator constructor(
        @JsonProperty("amount") val amount: Long
    ) : DialogueAction

    data class TakeCredits @JsonCreator constructor(
        @JsonProperty("amount") val amount: Long
    ) : DialogueAction

    data class GiveItem @JsonCreator constructor(
        @JsonProperty("templateId") val templateId: String,
        @JsonProperty("count") val count: Int = 1
    ) : DialogueAction

    data class TakeItem @JsonCreator constructor(
        @JsonProperty("templateId") val templateId: String,
        @JsonProperty("count") val count: Int = 1
    ) : DialogueAction

    data class AddReputation @JsonCreator constructor(
        @JsonProperty("factionId") val factionId: String,
        @JsonProperty("delta") val delta: Int
    ) : DialogueAction

    data class SetFlag @JsonCreator constructor(
        @JsonProperty("flagId") val flagId: String,
        @JsonProperty("value") val value: Boolean
    ) : DialogueAction

    data class StartMission @JsonCreator constructor(
        @JsonProperty("missionId") val missionId: String
    ) : DialogueAction

    data class CompleteMission @JsonCreator constructor(
        @JsonProperty("missionId") val missionId: String
    ) : DialogueAction

    data class FailMission @JsonCreator constructor(
        @JsonProperty("missionId") val missionId: String,
        @JsonProperty("reason") val reason: String = ""
    ) : DialogueAction

    data class TriggerEvent @JsonCreator constructor(
        @JsonProperty("eventId") val eventId: String,
        @JsonProperty("data") val data: Map<String, String> = emptyMap()
    ) : DialogueAction

    data class ModifyShipStat @JsonCreator constructor(
        @JsonProperty("stat") val stat: String,
        @JsonProperty("delta") val delta: Int
    ) : DialogueAction

    data class AddSkill @JsonCreator constructor(
        @JsonProperty("skillId") val skillId: String
    ) : DialogueAction

    data class UnlockSystem @JsonCreator constructor(
        @JsonProperty("systemId") val systemId: String
    ) : DialogueAction

    // TD-21.6-e: запуск/завершение Activity из диалога.
    data class StartActivity @JsonCreator constructor(
        @JsonProperty("activityId") val activityId: String
    ) : DialogueAction

    data class CompleteActivity @JsonCreator constructor(
        @JsonProperty("activityId") val activityId: String
    ) : DialogueAction
}
