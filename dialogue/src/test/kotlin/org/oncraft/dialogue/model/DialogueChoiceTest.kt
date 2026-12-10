package org.oncraft.dialogue.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class DialogueChoiceTest {

    @Test
    fun creation_with_id_and_text() {
        val choice = DialogueChoice(id = "c1", text = "Yes")
        assertEquals("c1", choice.id)
        assertEquals("Yes", choice.text)
    }

    @Test
    fun default_conditions_and_actions_empty() {
        val choice = DialogueChoice(id = "c1", text = "Yes")
        assertEquals(0, choice.conditions.size)
        assertEquals(0, choice.actions.size)
    }

    @Test
    fun next_node_id_null_means_ending() {
        val choice = DialogueChoice(id = "c1", text = "Yes", nextNodeId = null)
        assertNull(choice.nextNodeId)
    }
}
