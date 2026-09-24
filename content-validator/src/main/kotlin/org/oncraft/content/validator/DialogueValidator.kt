package org.oncraft.content.validator

import org.oncraft.dialogue.model.Dialogue
import org.oncraft.dialogue.model.DialogueAction
import org.oncraft.dialogue.model.DialogueTrigger

/**
 * Validates Dialogue cross-layer references.
 *
 * v1 scope:
 * - Internal navigation: choice.nextNodeId must exist in dialogue.nodes (ERROR + SKIP).
 * - Triggers: Npc/System (ERROR + SKIP), Facility/ShipBlueprint/ShipInRange (WARNING, no fix).
 * - Actions: StartMission/CompleteMission/FailMission/UnlockSystem (ERROR + SKIP),
 *   AddReputation (WARNING, no fix).
 *
 * NOT validated in v1:
 * - GiveItem/TakeItem templateId, AddSkill skillId, TriggerEvent eventId
 *   (no itemTemplateIds/skillIds/eventIds in ContentSnapshot).
 * - ShipInstance, Event, ScannerResult, Condition, Manual triggers.
 * - GiveCredits, TakeCredits, SetFlag, ModifyShipStat actions.
 *
 * Does NOT apply fixes. Only reports. Applying is done in AppContext.
 */
class DialogueValidator {

    fun validate(dialogues: List<Dialogue>, snapshot: ContentSnapshot): ValidationReport {
        val issues = mutableListOf<ValidationIssue>()
        for (dialogue in dialogues) {
            val source = "dialogue:${dialogue.id}"
            validateInternalNavigation(dialogue, source, issues)
            validateTriggers(dialogue, snapshot, source, issues)
            validateActions(dialogue, snapshot, source, issues)
        }
        return ValidationReport(issues)
    }

    private fun validateInternalNavigation(
        dialogue: Dialogue,
        source: String,
        issues: MutableList<ValidationIssue>
    ) {
        val nodeIds = dialogue.nodes.keys
        for (node in dialogue.nodes.values) {
            for (choice in node.choices) {
                val nextNodeId = choice.nextNodeId ?: continue
                if (nextNodeId !in nodeIds) {
                    issues += ValidationIssue(
                        severity = Severity.ERROR,
                        source = source,
                        field = "nodes.${node.id}.choices.${choice.id}.nextNodeId",
                        value = nextNodeId,
                        message = "nextNodeId '$nextNodeId' not found in dialogue nodes",
                        fix = FixHint(
                            field = "id",
                            action = FixAction.SKIP
                        )
                    )
                }
            }
        }
    }

    private fun validateTriggers(
        dialogue: Dialogue,
        snapshot: ContentSnapshot,
        source: String,
        issues: MutableList<ValidationIssue>
    ) {
        dialogue.triggers.forEachIndexed { index, trigger ->
            when (trigger) {
                is DialogueTrigger.Npc -> {
                    if (trigger.npcId !in snapshot.blueprintIds) {
                        issues += ValidationIssue(
                            severity = Severity.ERROR,
                            source = source,
                            field = "triggers[$index].npcId",
                            value = trigger.npcId,
                            message = "NPC blueprint '${trigger.npcId}' not found",
                            fix = FixHint(
                                field = "id",
                                action = FixAction.SKIP
                            )
                        )
                    }
                }
                is DialogueTrigger.System -> {
                    if (trigger.systemId !in snapshot.systemIds) {
                        issues += ValidationIssue(
                            severity = Severity.ERROR,
                            source = source,
                            field = "triggers[$index].systemId",
                            value = trigger.systemId,
                            message = "System '${trigger.systemId}' not found",
                            fix = FixHint(
                                field = "id",
                                action = FixAction.SKIP
                            )
                        )
                    }
                }
                is DialogueTrigger.Facility -> {
                    if (trigger.facilityId !in snapshot.facilityIds) {
                        issues += ValidationIssue(
                            severity = Severity.WARNING,
                            source = source,
                            field = "triggers[$index].facilityId",
                            value = trigger.facilityId,
                            message = "Facility '${trigger.facilityId}' not found; trigger will never fire",
                            fix = null
                        )
                    }
                }
                is DialogueTrigger.ShipBlueprint -> {
                    if (trigger.blueprintId !in snapshot.blueprintIds) {
                        issues += ValidationIssue(
                            severity = Severity.WARNING,
                            source = source,
                            field = "triggers[$index].blueprintId",
                            value = trigger.blueprintId,
                            message = "Ship blueprint '${trigger.blueprintId}' not found; trigger will never fire",
                            fix = null
                        )
                    }
                }
                is DialogueTrigger.ShipInRange -> {
                    if (trigger.blueprintId.isNotBlank() &&
                        trigger.blueprintId !in snapshot.blueprintIds
                    ) {
                        issues += ValidationIssue(
                            severity = Severity.WARNING,
                            source = source,
                            field = "triggers[$index].blueprintId",
                            value = trigger.blueprintId,
                            message = "Ship blueprint '${trigger.blueprintId}' not found; trigger will never fire",
                            fix = null
                        )
                    }
                }
                else -> {
                    // ShipInstance, Event, ScannerResult, Condition, Manual — not validated in v1.
                }
            }
        }
    }

    private fun validateActions(
        dialogue: Dialogue,
        snapshot: ContentSnapshot,
        source: String,
        issues: MutableList<ValidationIssue>
    ) {
        for (node in dialogue.nodes.values) {
            validateActionList(
                actions = node.onEnterActions,
                fieldPrefix = "nodes.${node.id}.onEnterActions",
                snapshot = snapshot,
                source = source,
                issues = issues
            )
            for (choice in node.choices) {
                validateActionList(
                    actions = choice.actions,
                    fieldPrefix = "nodes.${node.id}.choices.${choice.id}.actions",
                    snapshot = snapshot,
                    source = source,
                    issues = issues
                )
            }
        }
    }

    private fun validateActionList(
        actions: List<DialogueAction>,
        fieldPrefix: String,
        snapshot: ContentSnapshot,
        source: String,
        issues: MutableList<ValidationIssue>
    ) {
        actions.forEachIndexed { index, action ->
            when (action) {
                is DialogueAction.StartMission -> {
                    if (action.missionId !in snapshot.missionIds) {
                        issues += ValidationIssue(
                            severity = Severity.ERROR,
                            source = source,
                            field = "$fieldPrefix[$index].missionId",
                            value = action.missionId,
                            message = "Mission '${action.missionId}' not found",
                            fix = FixHint(
                                field = "id",
                                action = FixAction.SKIP
                            )
                        )
                    }
                }
                is DialogueAction.CompleteMission -> {
                    if (action.missionId !in snapshot.missionIds) {
                        issues += ValidationIssue(
                            severity = Severity.ERROR,
                            source = source,
                            field = "$fieldPrefix[$index].missionId",
                            value = action.missionId,
                            message = "Mission '${action.missionId}' not found",
                            fix = FixHint(
                                field = "id",
                                action = FixAction.SKIP
                            )
                        )
                    }
                }
                is DialogueAction.FailMission -> {
                    if (action.missionId !in snapshot.missionIds) {
                        issues += ValidationIssue(
                            severity = Severity.ERROR,
                            source = source,
                            field = "$fieldPrefix[$index].missionId",
                            value = action.missionId,
                            message = "Mission '${action.missionId}' not found",
                            fix = FixHint(
                                field = "id",
                                action = FixAction.SKIP
                            )
                        )
                    }
                }
                is DialogueAction.UnlockSystem -> {
                    if (action.systemId !in snapshot.systemIds) {
                        issues += ValidationIssue(
                            severity = Severity.ERROR,
                            source = source,
                            field = "$fieldPrefix[$index].systemId",
                            value = action.systemId,
                            message = "System '${action.systemId}' not found",
                            fix = FixHint(
                                field = "id",
                                action = FixAction.SKIP
                            )
                        )
                    }
                }
                is DialogueAction.AddReputation -> {
                    if (action.factionId !in snapshot.factionIds) {
                        issues += ValidationIssue(
                            severity = Severity.WARNING,
                            source = source,
                            field = "$fieldPrefix[$index].factionId",
                            value = action.factionId,
                            message = "Faction '${action.factionId}' not found; reputation change will be skipped at runtime",
                            fix = null
                        )
                    }
                }
                else -> {
                    // GiveCredits, TakeCredits, GiveItem, TakeItem, SetFlag,
                    // TriggerEvent, ModifyShipStat, AddSkill — not validated in v1.
                }
            }
        }
    }
}
