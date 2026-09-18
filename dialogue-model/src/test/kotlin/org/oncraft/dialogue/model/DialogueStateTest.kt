package org.oncraft.dialogue.model

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class DialogueStateTest {

    @Test
    fun start_creates_state_with_visited_start_node() {
        val node = DialogueNode(id = "start", text = "Hello")
        val dialogue = Dialogue(
            id = "test",
            startNodeId = "start",
            nodes = mapOf("start" to node)
        )
        val state = DialogueState.start(dialogue)
        assertEquals("test", state.dialogueId)
        assertEquals("start", state.currentNodeId)
        assertTrue(state.visitedNodeIds.contains("start"))
    }

    @Test
    fun move_to_updates_current_and_visited() {
        val state = DialogueState(
            dialogueId = "test",
            currentNodeId = "start",
            visitedNodeIds = setOf("start")
        )
        val updated = state.moveTo("next")
        assertEquals("next", updated.currentNodeId)
        assertTrue(updated.visitedNodeIds.contains("start"))
        assertTrue(updated.visitedNodeIds.contains("next"))
    }

    @Test
    fun is_at_start() {
        val state = DialogueState(
            dialogueId = "test",
            currentNodeId = "start",
            visitedNodeIds = setOf("start")
        )
        assertTrue(state.isAtStart)
    }

    @Test
    fun participants_empty_by_default() {
        val state = DialogueState(
            dialogueId = "test",
            currentNodeId = "start"
        )
        assertTrue(state.participants.isEmpty())
    }

    @Test
    fun initiator_id_null_by_default() {
        val state = DialogueState(
            dialogueId = "test",
            currentNodeId = "start"
        )
        assertNull(state.initiatorId)
    }

    @Test
    fun scope_default_only_me() {
        val state = DialogueState(
            dialogueId = "test",
            currentNodeId = "start"
        )
        assertEquals(DialogueScope.ONLY_ME, state.scope)
    }

    @Test
    fun custom_participants() {
        val state = DialogueState(
            dialogueId = "test",
            currentNodeId = "start",
            participants = setOf("player1", "npc_ryan")
        )
        assertEquals(2, state.participants.size)
        assertTrue(state.participants.contains("player1"))
    }

    @Test
    fun custom_initiator() {
        val state = DialogueState(
            dialogueId = "test",
            currentNodeId = "start",
            initiatorId = "player_123"
        )
        assertEquals("player_123", state.initiatorId)
    }

    @Test
    fun custom_scope() {
        val state = DialogueState(
            dialogueId = "test",
            currentNodeId = "start",
            scope = DialogueScope.ALL_PLAYERS
        )
        assertEquals(DialogueScope.ALL_PLAYERS, state.scope)
    }

    @Test
    fun start_dialogue_propagates_scope() {
        val node = DialogueNode(id = "start", text = "Hello")
        val dialogue = Dialogue(
            id = "test",
            startNodeId = "start",
            nodes = mapOf("start" to node),
            scope = DialogueScope.PLAYERS_IN_SYSTEM
        )
        val state = DialogueState.start(dialogue)
        assertEquals(DialogueScope.PLAYERS_IN_SYSTEM, state.scope)
    }
}
