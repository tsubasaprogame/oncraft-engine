package org.oncraft.dialogue.model

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DialogueNodeTest {

    @Test
    fun is_terminal_when_terminal_true() {
        val node = DialogueNode(id = "n1", text = "Hello", terminal = true)
        assertTrue(node.isTerminal)
    }

    @Test
    fun is_terminal_when_choices_empty() {
        val node = DialogueNode(id = "n1", text = "Hello", terminal = false)
        assertTrue(node.isTerminal)
    }

    @Test
    fun is_not_terminal_when_has_choices() {
        val choice = DialogueChoice(id = "c1", text = "Yes")
        val node = DialogueNode(
            id = "n1",
            text = "Hello",
            terminal = false,
            choices = listOf(choice)
        )
        assertFalse(node.isTerminal)
    }
}
