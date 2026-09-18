package org.oncraft.dialogue.model

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class DialogueSerializationTest {

    private val mapper = ObjectMapper().registerModule(KotlinModule.Builder().build())

    @Test
    fun dialogue_roundtrip_with_3_nodes() {
        val node1 = DialogueNode(id = "start", text = "Hello", choices = listOf(
            DialogueChoice(id = "c1", text = "Go", nextNodeId = "next")
        ))
        val node2 = DialogueNode(id = "next", text = "Next", choices = listOf(
            DialogueChoice(id = "c2", text = "End", nextNodeId = null)
        ))
        val node3 = DialogueNode(id = "end", text = "End")
        val dialogue = Dialogue(
            id = "test",
            title = "Test Dialogue",
            startNodeId = "start",
            nodes = mapOf("start" to node1, "next" to node2, "end" to node3)
        )
        val json = mapper.writeValueAsString(dialogue)
        val restored = mapper.readValue(json, Dialogue::class.java)
        assertEquals("test", restored.id)
        assertEquals("Test Dialogue", restored.title)
        assertEquals(3, restored.nodes.size)
    }

    @Test
    fun choice_with_conditions_and_actions() {
        val condition = DialogueCondition("hp > 0")
        val action = DialogueAction.GiveCredits(100L)
        val choice = DialogueChoice(
            id = "c1",
            text = "Take money",
            conditions = listOf(condition),
            actions = listOf(action),
            nextNodeId = "next"
        )
        val json = mapper.writeValueAsString(choice)
        val restored = mapper.readValue(json, DialogueChoice::class.java)
        assertEquals("c1", restored.id)
        assertEquals(1, restored.conditions.size)
        assertEquals(1, restored.actions.size)
    }

    @Test
    fun json_excludes_computed_properties() {
        val node = DialogueNode(id = "start", text = "Hello")
        val dialogue = Dialogue(
            id = "test",
            startNodeId = "start",
            nodes = mapOf("start" to node)
        )
        val json = mapper.writeValueAsString(dialogue)
        assertNotNull(json)
        assertEquals(false, json.contains("nodeCount"))
        assertEquals(false, json.contains("isTerminal"))
    }

    @Test
    fun dialogue_with_triggers_roundtrip() {
        val node = DialogueNode(id = "start", text = "Hello")
        val triggers = listOf(
            DialogueTrigger.Npc("captain_ryan"),
            DialogueTrigger.Event("galaxy.system_jumped")
        )
        val dialogue = Dialogue(
            id = "triggered",
            title = "Triggered Dialogue",
            startNodeId = "start",
            nodes = mapOf("start" to node),
            triggers = triggers
        )
        val json = mapper.writeValueAsString(dialogue)
        val restored = mapper.readValue(json, Dialogue::class.java)
        assertEquals("triggered", restored.id)
        assertEquals(2, restored.triggers.size)
        assertEquals("captain_ryan", (restored.triggers[0] as DialogueTrigger.Npc).npcId)
        assertEquals("galaxy.system_jumped", (restored.triggers[1] as DialogueTrigger.Event).eventType)
    }

    @Test
    fun dialogue_source_serializes_as_string() {
        val node = DialogueNode(id = "start", text = "Hello")
        val dialogue = Dialogue(
            id = "test",
            startNodeId = "start",
            nodes = mapOf("start" to node),
            source = DialogueSource.FACTION
        )
        val json = mapper.writeValueAsString(dialogue)
        assertEquals(true, json.contains("\"source\":\"FACTION\""))
    }

    @Test
    fun dialogue_scope_serializes_as_string() {
        val node = DialogueNode(id = "start", text = "Hello")
        val dialogue = Dialogue(
            id = "test",
            startNodeId = "start",
            nodes = mapOf("start" to node),
            scope = DialogueScope.PLAYERS_IN_SYSTEM
        )
        val json = mapper.writeValueAsString(dialogue)
        assertEquals(true, json.contains("\"scope\":\"PLAYERS_IN_SYSTEM\""))
    }

    @Test
    fun dialogue_mode_serializes_as_string() {
        val node = DialogueNode(id = "start", text = "Hello")
        val dialogue = Dialogue(
            id = "test",
            startNodeId = "start",
            nodes = mapOf("start" to node),
            mode = DialogueMode.OVERLAY
        )
        val json = mapper.writeValueAsString(dialogue)
        assertEquals(true, json.contains("\"mode\":\"OVERLAY\""))
    }

    @Test
    fun dialogue_priority_serializes_as_int() {
        val node = DialogueNode(id = "start", text = "Hello")
        val dialogue = Dialogue(
            id = "test",
            startNodeId = "start",
            nodes = mapOf("start" to node),
            priority = 10
        )
        val json = mapper.writeValueAsString(dialogue)
        assertEquals(true, json.contains("\"priority\":10"))
    }

    @Test
    fun dialogue_defaults_serialized() {
        val node = DialogueNode(id = "start", text = "Hello")
        val dialogue = Dialogue(
            id = "test",
            startNodeId = "start",
            nodes = mapOf("start" to node)
        )
        val json = mapper.writeValueAsString(dialogue)
        assertEquals(true, json.contains("\"source\":\"NPC\""))
        assertEquals(true, json.contains("\"scope\":\"ONLY_ME\""))
        assertEquals(true, json.contains("\"mode\":\"PAUSE\""))
        assertEquals(true, json.contains("\"priority\":0"))
        assertEquals(true, json.contains("\"triggers\":[]"))
    }

    @Test
    fun dialogue_state_serialization() {
        val state = DialogueState(
            dialogueId = "test",
            currentNodeId = "start",
            visitedNodeIds = setOf("start", "next"),
            participants = setOf("player1", "npc_1"),
            initiatorId = "player_123",
            scope = DialogueScope.ALL_PLAYERS
        )
        val json = mapper.writeValueAsString(state)
        val restored = mapper.readValue(json, DialogueState::class.java)
        assertEquals("test", restored.dialogueId)
        assertEquals("start", restored.currentNodeId)
        assertEquals(2, restored.visitedNodeIds.size)
        assertEquals(2, restored.participants.size)
        assertEquals("player_123", restored.initiatorId)
        assertEquals(DialogueScope.ALL_PLAYERS, restored.scope)
    }

    @Test
    fun dialogue_state_defaults_serialized() {
        val state = DialogueState(
            dialogueId = "test",
            currentNodeId = "start"
        )
        val json = mapper.writeValueAsString(state)
        assertEquals(true, json.contains("\"participants\":[]"))
        assertEquals(true, json.contains("\"initiatorId\":null"))
        assertEquals(true, json.contains("\"scope\":\"ONLY_ME\""))
    }
}
