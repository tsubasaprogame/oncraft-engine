package org.oncraft.dialogue.engine

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.dialogue.model.Dialogue
import org.oncraft.dialogue.model.DialogueNode
import org.oncraft.dialogue.model.DialogueChoice
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class DialogueEngineTest {

    private val registry = DialogueRegistry()
    private lateinit var engine: DialogueEngine
    private lateinit var dialogue: Dialogue

    @BeforeEach
    fun setUp() {
        val node1 = DialogueNode(
            id = "start",
            speaker = "NPC",
            text = "Hello, traveler!",
            choices = listOf(
                DialogueChoice(id = "c1", text = "Tell me about the galaxy", nextNodeId = "galaxy"),
                DialogueChoice(id = "c2", text = "Goodbye", nextNodeId = null)
            )
        )
        val node2 = DialogueNode(
            id = "galaxy",
            speaker = "NPC",
            text = "The galaxy is vast...",
            choices = listOf(
                DialogueChoice(id = "c3", text = "Thanks", nextNodeId = null)
            )
        )
        dialogue = Dialogue(
            id = "test_dialogue",
            title = "Test Dialogue",
            startNodeId = "start",
            nodes = mapOf("start" to node1, "galaxy" to node2)
        )
        registry.register(dialogue)
        engine = DialogueEngine(registry)
    }

    @Test
    fun start_creates_session() {
        val result = engine.start("test_dialogue", "npc_1")
        assertTrue(result is Result.Success)
        val session = (result as Result.Success).value
        assertEquals("test_dialogue", session.dialogueId)
        assertEquals("npc_1", session.npcId)
        assertEquals("start", session.state.currentNodeId)
    }

    @Test
    fun start_unknown_dialogue_returns_failure() {
        val result = engine.start("unknown", "npc_1")
        assertTrue(result is Result.Failure)
    }

    @Test
    fun getSession_returns_session() {
        val startResult = engine.start("test_dialogue", "npc_1")
        val session = (startResult as Result.Success).value
        val retrieved = engine.getSession(session.sessionId)
        assertNotNull(retrieved)
        assertEquals(session.sessionId, retrieved!!.sessionId)
    }

    @Test
    fun getSession_unknown_returns_null() {
        assertNull(engine.getSession("unknown_session"))
    }

    @Test
    fun getActiveChoices_returns_choices() {
        val startResult = engine.start("test_dialogue", "npc_1")
        val session = (startResult as Result.Success).value
        val choices = engine.getActiveChoices(session.sessionId, DialogueContext.EMPTY)
        assertEquals(2, choices.size)
    }

    @Test
    fun getActiveChoices_filters_by_flag_condition() {
        val node = DialogueNode(
            id = "start",
            speaker = "NPC",
            text = "Hello",
            choices = listOf(
                DialogueChoice(
                    id = "c1",
                    text = "Secret",
                    conditions = listOf(org.oncraft.dialogue.model.DialogueCondition("flag.secret")),
                    nextNodeId = null
                )
            )
        )
        val d = Dialogue(
            id = "flag_dialogue",
            startNodeId = "start",
            nodes = mapOf("start" to node)
        )
        registry.register(d)

        // Without flag
        val startResult1 = engine.start("flag_dialogue", "npc_1")
        val session1 = (startResult1 as Result.Success).value
        val choices1 = engine.getActiveChoices(session1.sessionId, DialogueContext.EMPTY)
        assertEquals(0, choices1.size)

        // With flag
        val ctx = DialogueContext(flags = mapOf("secret" to true))
        val startResult2 = engine.start("flag_dialogue", "npc_1")
        val session2 = (startResult2 as Result.Success).value
        val choices2 = engine.getActiveChoices(session2.sessionId, ctx)
        assertEquals(1, choices2.size)
    }

    @Test
    fun selectChoice_moves_to_next_node() {
        val startResult = engine.start("test_dialogue", "npc_1")
        val session = (startResult as Result.Success).value

        val result = engine.selectChoice(session.sessionId, "c1", DialogueContext.EMPTY)
        assertTrue(result is Result.Success)
        val execResult = (result as Result.Success).value
        assertEquals("galaxy", execResult.nextNodeId)
        assertEquals("galaxy", execResult.session.currentNodeId)
    }

    @Test
    fun selectChoice_terminal_returns_null_next_node() {
        val startResult = engine.start("test_dialogue", "npc_1")
        val session = (startResult as Result.Success).value

        val result = engine.selectChoice(session.sessionId, "c2", DialogueContext.EMPTY)
        assertTrue(result is Result.Success)
        val execResult = (result as Result.Success).value
        assertNull(execResult.nextNodeId)
    }

    @Test
    fun selectChoice_unknown_session_returns_failure() {
        val result = engine.selectChoice("unknown", "c1", DialogueContext.EMPTY)
        assertTrue(result is Result.Failure)
    }

    @Test
    fun selectChoice_unknown_choice_returns_failure() {
        val startResult = engine.start("test_dialogue", "npc_1")
        val session = (startResult as Result.Success).value

        val result = engine.selectChoice(session.sessionId, "unknown", DialogueContext.EMPTY)
        assertTrue(result is Result.Failure)
    }

    @Test
    fun selectChoice_condition_not_met_returns_failure() {
        val node = DialogueNode(
            id = "start",
            speaker = "NPC",
            text = "Hello",
            choices = listOf(
                DialogueChoice(
                    id = "c1",
                    text = "Secret",
                    conditions = listOf(org.oncraft.dialogue.model.DialogueCondition("flag.secret")),
                    nextNodeId = null
                )
            )
        )
        val d = Dialogue(
            id = "cond_dialogue",
            startNodeId = "start",
            nodes = mapOf("start" to node)
        )
        registry.register(d)

        val startResult = engine.start("cond_dialogue", "npc_1")
        val session = (startResult as Result.Success).value

        // Try to select without flag
        val result = engine.selectChoice(session.sessionId, "c1", DialogueContext.EMPTY)
        assertTrue(result is Result.Failure)
    }

    @Test
    fun selectChoice_collects_actions() {
        val node1 = DialogueNode(
            id = "start",
            speaker = "NPC",
            text = "Hello",
            choices = listOf(
                DialogueChoice(
                    id = "c1",
                    text = "Give me credits",
                    actions = listOf(
                        org.oncraft.dialogue.model.DialogueAction.GiveCredits(100)
                    ),
                    nextNodeId = "end"
                )
            )
        )
        val node2 = DialogueNode(
            id = "end",
            speaker = "NPC",
            text = "Here you go!",
            onEnterActions = listOf(
                org.oncraft.dialogue.model.DialogueAction.SetFlag("credits_given", true)
            ),
            choices = emptyList()
        )
        val d = Dialogue(
            id = "action_dialogue",
            startNodeId = "start",
            nodes = mapOf("start" to node1, "end" to node2)
        )
        registry.register(d)

        val startResult = engine.start("action_dialogue", "npc_1")
        val session = (startResult as Result.Success).value

        val result = engine.selectChoice(session.sessionId, "c1", DialogueContext.EMPTY)
        assertTrue(result is Result.Success)
        val execResult = (result as Result.Success).value

        // Should have 2 actions: one from onEnterActions of "end" node, one from choice
        assertEquals(2, execResult.executedActions.size)
        assertTrue(execResult.executedActions.any { it is org.oncraft.dialogue.model.DialogueAction.SetFlag })
        assertTrue(execResult.executedActions.any { it is org.oncraft.dialogue.model.DialogueAction.GiveCredits })
    }

    @Test
    fun closeSession_removes_session() {
        val startResult = engine.start("test_dialogue", "npc_1")
        val session = (startResult as Result.Success).value

        assertTrue(engine.closeSession(session.sessionId))
        assertNull(engine.getSession(session.sessionId))
    }

    @Test
    fun closeSession_unknown_returns_false() {
        assertFalse(engine.closeSession("unknown"))
    }

    @Test
    fun activeSessions_returns_all_sessions() {
        engine.start("test_dialogue", "npc_1")
        engine.start("test_dialogue", "npc_2")
        assertEquals(2, engine.activeSessions().size)
    }

    @Test
    fun visited_nodes_tracked() {
        val startResult = engine.start("test_dialogue", "npc_1")
        val session = (startResult as Result.Success).value
        assertEquals(1, session.state.visitedNodeIds.size)
        assertTrue(session.state.visitedNodeIds.contains("start"))

        engine.selectChoice(session.sessionId, "c1", DialogueContext.EMPTY)
        val session2 = engine.getSession(session.sessionId)!!
        assertEquals(2, session2.state.visitedNodeIds.size)
        assertTrue(session2.state.visitedNodeIds.contains("galaxy"))
    }

    @Test
    fun is_at_start_true_initially() {
        val startResult = engine.start("test_dialogue", "npc_1")
        val session = (startResult as Result.Success).value
        assertTrue(session.state.isAtStart)
    }

    @Test
    fun is_at_start_false_after_move() {
        val startResult = engine.start("test_dialogue", "npc_1")
        val session = (startResult as Result.Success).value
        engine.selectChoice(session.sessionId, "c1", DialogueContext.EMPTY)
        val session2 = engine.getSession(session.sessionId)!!
        assertFalse(session2.state.isAtStart)
    }
}
