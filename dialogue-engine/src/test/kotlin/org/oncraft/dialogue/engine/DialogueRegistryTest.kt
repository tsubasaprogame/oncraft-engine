package org.oncraft.dialogue.engine

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.dialogue.model.Dialogue
import org.oncraft.dialogue.model.DialogueNode
import org.oncraft.dialogue.model.DialogueChoice
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class DialogueRegistryTest {

    private val registry = DialogueRegistry()
    private lateinit var dialogue: Dialogue

    @BeforeEach
    fun setUp() {
        val node = DialogueNode(
            id = "start",
            speaker = "NPC",
            text = "Hello",
            choices = listOf(
                DialogueChoice(id = "c1", text = "Hi", nextNodeId = null)
            )
        )
        dialogue = Dialogue(
            id = "test_dialogue",
            title = "Test Dialogue",
            startNodeId = "start",
            nodes = mapOf("start" to node)
        )
    }

    @Test
    fun register_and_get() {
        registry.register(dialogue)
        assertEquals(dialogue, registry.get("test_dialogue"))
    }

    @Test
    fun get_unknown_returns_null() {
        assertNull(registry.get("unknown"))
    }

    @Test
    fun require_success() {
        registry.register(dialogue)
        val result = registry.require("test_dialogue")
        assertTrue(result is Result.Success)
        assertEquals(dialogue, (result as Result.Success).value)
    }

    @Test
    fun require_unknown_returns_failure() {
        val result = registry.require("unknown")
        assertTrue(result is Result.Failure)
    }

    @Test
    fun all_returns_all_dialogues() {
        registry.register(dialogue)
        val dialogue2 = Dialogue(
            id = "test_dialogue_2",
            startNodeId = "start",
            nodes = mapOf("start" to dialogue.findNode("start")!!)
        )
        registry.register(dialogue2)
        assertEquals(2, registry.all().size)
    }

    @Test
    fun size_returns_correct_count() {
        assertEquals(0, registry.size())
        registry.register(dialogue)
        assertEquals(1, registry.size())
        val dialogue2 = Dialogue(
            id = "test_dialogue_2",
            startNodeId = "start",
            nodes = mapOf("start" to dialogue.findNode("start")!!)
        )
        registry.register(dialogue2)
        assertEquals(2, registry.size())
    }

    @Test
    fun clear_removes_all() {
        registry.register(dialogue)
        registry.clear()
        assertEquals(0, registry.size())
        assertNull(registry.get("test_dialogue"))
    }
}
