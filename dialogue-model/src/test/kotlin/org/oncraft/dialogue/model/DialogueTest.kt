package org.oncraft.dialogue.model

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class DialogueTest {

    @Test
    fun creation_with_required_fields() {
        val node = DialogueNode(
            id = "start",
            text = "Hello"
        )
        val dialogue = Dialogue(
            id = "test_dialogue",
            startNodeId = "start",
            nodes = mapOf("start" to node)
        )
        assertEquals("test_dialogue", dialogue.id)
        assertEquals(1, dialogue.nodeCount)
    }

    @Test
    fun defaults_source_npc() {
        val node = DialogueNode(id = "start", text = "Hello")
        val dialogue = Dialogue(
            id = "test",
            startNodeId = "start",
            nodes = mapOf("start" to node)
        )
        assertEquals(DialogueSource.NPC, dialogue.source)
    }

    @Test
    fun defaults_scope_only_me() {
        val node = DialogueNode(id = "start", text = "Hello")
        val dialogue = Dialogue(
            id = "test",
            startNodeId = "start",
            nodes = mapOf("start" to node)
        )
        assertEquals(DialogueScope.ONLY_ME, dialogue.scope)
    }

    @Test
    fun defaults_mode_pause() {
        val node = DialogueNode(id = "start", text = "Hello")
        val dialogue = Dialogue(
            id = "test",
            startNodeId = "start",
            nodes = mapOf("start" to node)
        )
        assertEquals(DialogueMode.PAUSE, dialogue.mode)
    }

    @Test
    fun defaults_priority_zero() {
        val node = DialogueNode(id = "start", text = "Hello")
        val dialogue = Dialogue(
            id = "test",
            startNodeId = "start",
            nodes = mapOf("start" to node)
        )
        assertEquals(0, dialogue.priority)
    }

    @Test
    fun defaults_triggers_empty() {
        val node = DialogueNode(id = "start", text = "Hello")
        val dialogue = Dialogue(
            id = "test",
            startNodeId = "start",
            nodes = mapOf("start" to node)
        )
        assertTrue(dialogue.triggers.isEmpty())
    }

    @Test
    fun creation_with_faction_source() {
        val node = DialogueNode(id = "start", text = "Hello")
        val dialogue = Dialogue(
            id = "faction_dialogue",
            source = DialogueSource.FACTION,
            startNodeId = "start",
            nodes = mapOf("start" to node)
        )
        assertEquals(DialogueSource.FACTION, dialogue.source)
    }

    @Test
    fun creation_with_overlay_mode() {
        val node = DialogueNode(id = "start", text = "Hello")
        val dialogue = Dialogue(
            id = "overlay_dialogue",
            mode = DialogueMode.OVERLAY,
            startNodeId = "start",
            nodes = mapOf("start" to node)
        )
        assertEquals(DialogueMode.OVERLAY, dialogue.mode)
    }

    @Test
    fun creation_with_triggers() {
        val node = DialogueNode(id = "start", text = "Hello")
        val triggers = listOf(
            DialogueTrigger.Npc("captain_ryan"),
            DialogueTrigger.System("sol")
        )
        val dialogue = Dialogue(
            id = "triggered_dialogue",
            startNodeId = "start",
            nodes = mapOf("start" to node),
            triggers = triggers
        )
        assertEquals(2, dialogue.triggers.size)
        assertEquals("captain_ryan", (dialogue.triggers[0] as DialogueTrigger.Npc).npcId)
        assertEquals("sol", (dialogue.triggers[1] as DialogueTrigger.System).systemId)
    }

    @Test
    fun blank_id_throws() {
        val exception = assertThrows<IllegalArgumentException> {
            Dialogue(
                id = "",
                startNodeId = "start",
                nodes = emptyMap()
            )
        }
    }

    @Test
    fun blank_id_throws_whitespace() {
        val exception = assertThrows<IllegalArgumentException> {
            Dialogue(
                id = "   ",
                startNodeId = "start",
                nodes = emptyMap()
            )
        }
    }

    @Test
    fun startNodeId_not_found_throws() {
        val exception = assertThrows<IllegalArgumentException> {
            Dialogue(
                id = "test",
                startNodeId = "missing",
                nodes = mapOf("start" to DialogueNode("start", text = "Hello"))
            )
        }
    }

    @Test
    fun startNode_returns_correct_node() {
        val node = DialogueNode(id = "start", text = "Hello")
        val dialogue = Dialogue(
            id = "test",
            startNodeId = "start",
            nodes = mapOf("start" to node)
        )
        assertEquals("Hello", dialogue.startNode().text)
    }

    @Test
    fun findNode_by_id() {
        val node = DialogueNode(id = "start", text = "Hello")
        val dialogue = Dialogue(
            id = "test",
            startNodeId = "start",
            nodes = mapOf("start" to node)
        )
        val found = dialogue.findNode("start")
        assertEquals("Hello", found?.text)
    }
}
