package org.oncraft.dialogue.engine

import org.oncraft.dialogue.model.Dialogue
import org.oncraft.dialogue.model.DialogueNode
import org.oncraft.dialogue.model.DialogueChoice
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class DialogueEngineIntegrationTest {

    @Test
    fun full_dialogue_flow_with_actions() {
        val registry = DialogueRegistry()
        val engine = DialogueEngine(registry)

        // Create dialogue with actions
        val node1 = DialogueNode(
            id = "start",
            speaker = "Captain",
            text = "I need your help finding my brother.",
            onEnterActions = listOf(
                org.oncraft.dialogue.model.DialogueAction.SetFlag("brother_quest_available", true)
            ),
            choices = listOf(
                DialogueChoice(
                    id = "accept",
                    text = "I'll help you!",
                    actions = listOf(
                        org.oncraft.dialogue.model.DialogueAction.StartMission("find_brother")
                    ),
                    nextNodeId = "thankyou"
                ),
                DialogueChoice(
                    id = "decline",
                    text = "Not my problem.",
                    nextNodeId = null
                )
            )
        )
        val node2 = DialogueNode(
            id = "thankyou",
            speaker = "Captain",
            text = "Thank you, traveler! Here's some credits.",
            onEnterActions = listOf(
                org.oncraft.dialogue.model.DialogueAction.GiveCredits(500),
                org.oncraft.dialogue.model.DialogueAction.AddReputation("alliance", 10)
            ),
            choices = emptyList()
        )

        val dialogue = Dialogue(
            id = "find_brother_dialogue",
            title = "Find My Brother",
            startNodeId = "start",
            nodes = mapOf("start" to node1, "thankyou" to node2)
        )
        registry.register(dialogue)

        // Start dialogue
        val startResult = engine.start("find_brother_dialogue", "captain_ryan")
        assertTrue(startResult is org.oncraft.core.errors.Result.Success)
        val session = (startResult as org.oncraft.core.errors.Result.Success).value

        // Check onEnterActions were collected
        assertEquals("start", session.state.currentNodeId)

        // Get choices
        val choices = engine.getActiveChoices(session.sessionId, DialogueContext.EMPTY)
        assertEquals(2, choices.size)

        // Accept mission
        val acceptResult = engine.selectChoice(session.sessionId, "accept", DialogueContext.EMPTY)
        assertTrue(acceptResult is org.oncraft.core.errors.Result.Success)
        val execResult = (acceptResult as org.oncraft.core.errors.Result.Success).value

        assertEquals("thankyou", execResult.nextNodeId)
        assertEquals(3, execResult.executedActions.size) // StartMission + GiveCredits + AddReputation

        // Check session updated
        val updatedSession = engine.getSession(session.sessionId)!!
        assertEquals("thankyou", updatedSession.state.currentNodeId)

        // Terminal node - no choices
        val terminalChoices = engine.getActiveChoices(session.sessionId, DialogueContext.EMPTY)
        assertTrue(terminalChoices.isEmpty())

        // Close session
        assertTrue(engine.closeSession(session.sessionId))
        assertNull(engine.getSession(session.sessionId))
    }

    @Test
    fun dialogue_with_flag_gated_choice() {
        val registry = DialogueRegistry()
        val engine = DialogueEngine(registry)

        val node = DialogueNode(
            id = "start",
            speaker = "Guard",
            text = "Halt! Who goes there?",
            choices = listOf(
                DialogueChoice(
                    id = "show_pass",
                    text = "I have a pass.",
                    conditions = listOf(org.oncraft.dialogue.model.DialogueCondition("flag.has_pass")),
                    actions = listOf(
                        org.oncraft.dialogue.model.DialogueAction.SetFlag("pass_used", true),
                        org.oncraft.dialogue.model.DialogueAction.TriggerEvent("gate_opened")
                    ),
                    nextNodeId = "pass_granted"
                ),
                DialogueChoice(
                    id = "fight",
                    text = "Fight!",
                    nextNodeId = "fight"
                )
            )
        )
        val node2 = DialogueNode(
            id = "pass_granted",
            speaker = "Guard",
            text = "You may pass.",
            choices = emptyList()
        )
        val node3 = DialogueNode(
            id = "fight",
            speaker = "Guard",
            text = "Prepare to fight!",
            choices = emptyList()
        )

        val dialogue = Dialogue(
            id = "gate_dialogue",
            startNodeId = "start",
            nodes = mapOf("start" to node, "pass_granted" to node2, "fight" to node3)
        )
        registry.register(dialogue)

        // Without pass - only fight option
        val startResult = engine.start("gate_dialogue", "guard_1")
        val session = (startResult as org.oncraft.core.errors.Result.Success).value
        val choicesNoPass = engine.getActiveChoices(session.sessionId, DialogueContext.EMPTY)
        assertEquals(1, choicesNoPass.size)
        assertEquals("fight", choicesNoPass[0].id)

        // With pass - both options available
        val ctx = DialogueContext(flags = mapOf("has_pass" to true))
        val choicesWithPass = engine.getActiveChoices(session.sessionId, ctx)
        assertEquals(2, choicesWithPass.size)

        // Select fight
        val fightResult = engine.selectChoice(session.sessionId, "fight", DialogueContext.EMPTY)
        assertTrue(fightResult is org.oncraft.core.errors.Result.Success)
        val fightExec = (fightResult as org.oncraft.core.errors.Result.Success).value
        assertEquals("fight", fightExec.nextNodeId)
    }

    @Test
    fun dialogue_with_dialogue_completed_condition() {
        val registry = DialogueRegistry()
        val engine = DialogueEngine(registry)

        val node = DialogueNode(
            id = "start",
            speaker = "Elder",
            text = "Welcome, hero.",
            choices = listOf(
                DialogueChoice(
                    id = "special",
                    text = "Show me the secret path.",
                    conditions = listOf(org.oncraft.dialogue.model.DialogueCondition("dialogue.tutorial_done")),
                    nextNodeId = null
                )
            )
        )

        val dialogue = Dialogue(
            id = "elder_dialogue",
            startNodeId = "start",
            nodes = mapOf("start" to node)
        )
        registry.register(dialogue)

        // Without tutorial_done
        val startResult = engine.start("elder_dialogue", "elder_1")
        val session = (startResult as org.oncraft.core.errors.Result.Success).value
        val choices = engine.getActiveChoices(session.sessionId, DialogueContext.EMPTY)
        assertEquals(0, choices.size)

        // With tutorial_done
        val ctx = DialogueContext(completedDialogueIds = setOf("tutorial_done"))
        val choices2 = engine.getActiveChoices(session.sessionId, ctx)
        assertEquals(1, choices2.size)
    }

    @Test
    fun multiple_sessions_independent() {
        val registry = DialogueRegistry()
        val engine = DialogueEngine(registry)

        val node = DialogueNode(
            id = "start",
            speaker = "NPC",
            text = "Hello",
            choices = listOf(
                DialogueChoice(id = "c1", text = "Hi", nextNodeId = null)
            )
        )
        val dialogue = Dialogue(
            id = "test",
            startNodeId = "start",
            nodes = mapOf("start" to node)
        )
        registry.register(dialogue)

        val s1 = (engine.start("test", "npc_1") as org.oncraft.core.errors.Result.Success).value
        val s2 = (engine.start("test", "npc_2") as org.oncraft.core.errors.Result.Success).value

        // Different sessions, different IDs
        assertNotEquals(s1.sessionId, s2.sessionId)
        assertEquals("npc_1", s1.npcId)
        assertEquals("npc_2", s2.npcId)

        // Both have same choices
        assertEquals(
            engine.getActiveChoices(s1.sessionId, DialogueContext.EMPTY).size,
            engine.getActiveChoices(s2.sessionId, DialogueContext.EMPTY).size
        )

        // Close one, other still exists
        engine.closeSession(s1.sessionId)
        assertNull(engine.getSession(s1.sessionId))
        assertNotNull(engine.getSession(s2.sessionId))
    }

    @Test
    fun dialogue_with_item_condition() {
        val registry = DialogueRegistry()
        val engine = DialogueEngine(registry)

        val node = DialogueNode(
            id = "start",
            speaker = "Merchant",
            text = "I'll trade with you.",
            choices = listOf(
                DialogueChoice(
                    id = "trade",
                    text = "Show me your wares.",
                    conditions = listOf(org.oncraft.dialogue.model.DialogueCondition("flag.trader")),
                    actions = listOf(
                        org.oncraft.dialogue.model.DialogueAction.TakeItem("credits", 100),
                        org.oncraft.dialogue.model.DialogueAction.GiveItem("artifact", 1)
                    ),
                    nextNodeId = null
                )
            )
        )

        val dialogue = Dialogue(
            id = "merchant_dialogue",
            startNodeId = "start",
            nodes = mapOf("start" to node)
        )
        registry.register(dialogue)

        // Without trader flag
        val startResult = engine.start("merchant_dialogue", "merchant_1")
        val session = (startResult as org.oncraft.core.errors.Result.Success).value
        val choices = engine.getActiveChoices(session.sessionId, DialogueContext.EMPTY)
        assertEquals(0, choices.size)

        // With trader flag
        val ctx = DialogueContext(flags = mapOf("trader" to true))
        val choices2 = engine.getActiveChoices(session.sessionId, ctx)
        assertEquals(1, choices2.size)
    }

    @Test
    fun dialogue_with_system_unlock_action() {
        val registry = DialogueRegistry()
        val engine = DialogueEngine(registry)

        val node = DialogueNode(
            id = "start",
            speaker = "Navigator",
            text = "I know a secret system.",
            choices = listOf(
                DialogueChoice(
                    id = "unlock",
                    text = "Tell me!",
                    actions = listOf(
                        org.oncraft.dialogue.model.DialogueAction.UnlockSystem("secret_system")
                    ),
                    nextNodeId = null
                )
            )
        )

        val dialogue = Dialogue(
            id = "navigator_dialogue",
            startNodeId = "start",
            nodes = mapOf("start" to node)
        )
        registry.register(dialogue)

        val startResult = engine.start("navigator_dialogue", "navigator_1")
        val session = (startResult as org.oncraft.core.errors.Result.Success).value

        val result = engine.selectChoice(session.sessionId, "unlock", DialogueContext.EMPTY)
        assertTrue(result is org.oncraft.core.errors.Result.Success)
        val execResult = (result as org.oncraft.core.errors.Result.Success).value

        assertEquals(1, execResult.executedActions.size)
        assertTrue(execResult.executedActions[0] is org.oncraft.dialogue.model.DialogueAction.UnlockSystem)
    }
}
