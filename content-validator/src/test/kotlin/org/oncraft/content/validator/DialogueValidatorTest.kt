package org.oncraft.content.validator

import org.oncraft.dialogue.model.Dialogue
import org.oncraft.dialogue.model.DialogueAction
import org.oncraft.dialogue.model.DialogueChoice
import org.oncraft.dialogue.model.DialogueNode
import org.oncraft.dialogue.model.DialogueTrigger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DialogueValidatorTest {

    private fun node(
        id: String,
        nextNodeId: String? = null,
        choiceActions: List<DialogueAction> = emptyList(),
        onEnterActions: List<DialogueAction> = emptyList()
    ): DialogueNode = DialogueNode(
        id = id,
        text = "text",
        choices = if (nextNodeId != null || choiceActions.isNotEmpty()) {
            listOf(
                DialogueChoice(
                    id = "c1",
                    text = "go",
                    actions = choiceActions,
                    nextNodeId = nextNodeId
                )
            )
        } else {
            emptyList()
        },
        onEnterActions = onEnterActions
    )

    private fun dialogue(
        id: String = "d1",
        nodes: Map<String, DialogueNode> = mapOf("n1" to node("n1")),
        triggers: List<DialogueTrigger> = emptyList()
    ): Dialogue = Dialogue(
        id = id,
        title = "Test",
        startNodeId = nodes.keys.first(),
        nodes = nodes,
        triggers = triggers
    )

    private fun snapshot(
        systems: Set<String> = emptySet(),
        facilities: Set<String> = emptySet(),
        factions: Set<String> = emptySet(),
        missions: Set<String> = emptySet(),
        blueprints: Set<String> = emptySet()
    ): ContentSnapshot = ContentSnapshot(
        systemIds = systems,
        planetIds = emptySet(),
        facilityIds = facilities,
        factionIds = factions,
        blueprintIds = blueprints,
        dialogueIds = emptySet()
    )

    @Test
    fun valid_dialogue_without_triggers_has_no_issues() {
        val report = DialogueValidator().validate(
            listOf(dialogue()),
            snapshot()
        )
        assertTrue(report.isValid)
        assertEquals(0, report.errorCount)
        assertEquals(0, report.warningCount)
    }

    @Test
    fun broken_next_node_id_is_error_with_skip() {
        val report = DialogueValidator().validate(
            listOf(
                dialogue(
                    nodes = mapOf(
                        "n1" to node("n1", nextNodeId = "missing"),
                        "n2" to node("n2")
                    )
                )
            ),
            snapshot()
        )
        assertEquals(1, report.errorCount)
        val issue = report.issues.first()
        assertEquals("nodes.n1.choices.c1.nextNodeId", issue.field)
        assertEquals(FixAction.SKIP, issue.fix?.action)
    }

    @Test
    fun valid_next_node_id_has_no_issues() {
        val report = DialogueValidator().validate(
            listOf(
                dialogue(
                    nodes = mapOf(
                        "n1" to node("n1", nextNodeId = "n2"),
                        "n2" to node("n2")
                    )
                )
            ),
            snapshot()
        )
        assertEquals(0, report.errorCount)
        assertEquals(0, report.warningCount)
    }

    @Test
    fun missing_npc_trigger_is_error_with_skip() {
        val report = DialogueValidator().validate(
            listOf(dialogue(triggers = listOf(DialogueTrigger.Npc("npc_x")))),
            snapshot(blueprints = setOf("npc_y"))
        )
        assertEquals(1, report.errorCount)
        val issue = report.issues.first()
        assertEquals("triggers[0].npcId", issue.field)
        assertEquals(FixAction.SKIP, issue.fix?.action)
    }

    @Test
    fun missing_system_trigger_is_error_with_skip() {
        val report = DialogueValidator().validate(
            listOf(dialogue(triggers = listOf(DialogueTrigger.System("nowhere")))),
            snapshot(systems = setOf("sol"))
        )
        assertEquals(1, report.errorCount)
        val issue = report.issues.first()
        assertEquals("triggers[0].systemId", issue.field)
        assertEquals(FixAction.SKIP, issue.fix?.action)
    }

    @Test
    fun missing_facility_trigger_is_warning_without_fix() {
        val report = DialogueValidator().validate(
            listOf(dialogue(triggers = listOf(DialogueTrigger.Facility("bar")))),
            snapshot(facilities = setOf("market"))
        )
        assertTrue(report.isValid)
        assertEquals(1, report.warningCount)
        val issue = report.issues.first()
        assertEquals("triggers[0].facilityId", issue.field)
        assertNull(issue.fix)
    }

    @Test
    fun missing_ship_blueprint_trigger_is_warning_without_fix() {
        val report = DialogueValidator().validate(
            listOf(dialogue(triggers = listOf(DialogueTrigger.ShipBlueprint("ship_x")))),
            snapshot(blueprints = setOf("ship_y"))
        )
        assertTrue(report.isValid)
        assertEquals(1, report.warningCount)
        val issue = report.issues.first()
        assertEquals("triggers[0].blueprintId", issue.field)
        assertNull(issue.fix)
    }

    @Test
    fun missing_ship_in_range_blueprint_is_warning() {
        val report = DialogueValidator().validate(
            listOf(
                dialogue(
                    triggers = listOf(
                        DialogueTrigger.ShipInRange(blueprintId = "ship_x", rangeUnits = 50.0)
                    )
                )
            ),
            snapshot(blueprints = setOf("ship_y"))
        )
        assertTrue(report.isValid)
        assertEquals(1, report.warningCount)
        assertEquals("triggers[0].blueprintId", report.issues.first().field)
    }

    @Test
    fun blank_ship_in_range_blueprint_is_ok() {
        val report = DialogueValidator().validate(
            listOf(
                dialogue(
                    triggers = listOf(
                        DialogueTrigger.ShipInRange(blueprintId = "", rangeUnits = 50.0)
                    )
                )
            ),
            snapshot(blueprints = setOf("ship_y"))
        )
        assertTrue(report.isValid)
        assertEquals(0, report.warningCount)
    }

    @Test
    fun missing_mission_in_start_mission_action_is_error_with_skip() {
        // TD-145: StartMission — legacy-действие, удалённое вместе с mission-системой
        // в TD-110. DialogueValidator намеренно его не валидирует (см. validateActionList).
        val report = DialogueValidator().validate(
            listOf(
                dialogue(
                    nodes = mapOf(
                        "n1" to node(
                            "n1",
                            onEnterActions = listOf(DialogueAction.StartMission("m_x"))
                        )
                    )
                )
            ),
            snapshot(missions = setOf("m_y"))
        )
        assertEquals(0, report.errorCount)
        assertTrue(report.isValid)
    }

    @Test
    fun missing_system_in_unlock_system_action_is_error() {
        val report = DialogueValidator().validate(
            listOf(
                dialogue(
                    nodes = mapOf(
                        "n1" to node(
                            "n1",
                            onEnterActions = listOf(DialogueAction.UnlockSystem("nowhere"))
                        )
                    )
                )
            ),
            snapshot(systems = setOf("sol"))
        )
        assertEquals(1, report.errorCount)
        val issue = report.issues.first()
        assertEquals("nodes.n1.onEnterActions[0].systemId", issue.field)
        assertEquals(FixAction.SKIP, issue.fix?.action)
    }

    @Test
    fun missing_faction_in_add_reputation_is_warning_without_fix() {
        val report = DialogueValidator().validate(
            listOf(
                dialogue(
                    nodes = mapOf(
                        "n1" to node(
                            "n1",
                            onEnterActions = listOf(DialogueAction.AddReputation("f_x", 10))
                        )
                    )
                )
            ),
            snapshot(factions = setOf("f_y"))
        )
        assertTrue(report.isValid)
        assertEquals(1, report.warningCount)
        val issue = report.issues.first()
        assertEquals("nodes.n1.onEnterActions[0].factionId", issue.field)
        assertNull(issue.fix)
    }

    @Test
    fun manual_trigger_is_ignored() {
        val report = DialogueValidator().validate(
            listOf(dialogue(triggers = listOf(DialogueTrigger.Manual("m1")))),
            snapshot()
        )
        assertTrue(report.isValid)
        assertEquals(0, report.warningCount)
        assertEquals(0, report.errorCount)
    }

    @Test
    fun multiple_issues_accumulate() {
        val report = DialogueValidator().validate(
            listOf(
                dialogue(
                    nodes = mapOf(
                        "n1" to node(
                            "n1",
                            nextNodeId = "missing",
                            onEnterActions = listOf(DialogueAction.StartMission("m_x"))
                        )
                    ),
                    triggers = listOf(DialogueTrigger.System("nowhere"))
                )
            ),
            snapshot(systems = setOf("sol"), missions = setOf("m_y"))
        )
        // TD-145: ожидали 3 (missing nextNodeId + StartMission + missing system).
        // StartMission больше не валидируется (TD-110) → 2.
        assertEquals(2, report.errorCount)
    }
}
