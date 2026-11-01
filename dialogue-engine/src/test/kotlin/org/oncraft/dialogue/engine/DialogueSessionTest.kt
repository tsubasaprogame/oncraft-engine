package org.oncraft.dialogue.engine

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class DialogueSessionTest {

    @Test
    fun session_has_all_fields() {
        val session = DialogueSession(
            sessionId = "s1",
            dialogueId = "d1",
            npcId = "npc1",
            dialogue = org.oncraft.dialogue.model.Dialogue(
                id = "d1",
                startNodeId = "n1",
                nodes = mapOf(
                    "n1" to org.oncraft.dialogue.model.DialogueNode(
                        id = "n1",
                        speaker = "NPC",
                        text = "Hello",
                        choices = emptyList()
                    )
                )
            ),
            state = org.oncraft.dialogue.model.DialogueState(
                dialogueId = "d1",
                currentNodeId = "n1",
                visitedNodeIds = setOf("n1")
            )
        )
        assertEquals("s1", session.sessionId)
        assertEquals("d1", session.dialogueId)
        assertEquals("npc1", session.npcId)
        assertEquals("d1", session.dialogue.id)
        assertEquals("n1", session.state.currentNodeId)
    }

    @Test
    fun copy_updates_field() {
        val node = org.oncraft.dialogue.model.DialogueNode(
            id = "n1",
            speaker = "NPC",
            text = "Hello",
            choices = emptyList()
        )
        val dialogue = org.oncraft.dialogue.model.Dialogue(
            id = "d1",
            startNodeId = "n1",
            nodes = mapOf("n1" to node)
        )
        val state = org.oncraft.dialogue.model.DialogueState(
            dialogueId = "d1",
            currentNodeId = "n1",
            visitedNodeIds = setOf("n1")
        )
        val session = DialogueSession(
            sessionId = "s1",
            dialogueId = "d1",
            npcId = "npc1",
            dialogue = dialogue,
            state = state
        )

        val newState = state.moveTo("n2")
        val updated = session.copy(state = newState)

        assertEquals("s1", updated.sessionId)
        assertEquals("n2", updated.state.currentNodeId)
    }

    @Test
    fun session_npc_id_stored() {
        val session = DialogueSession(
            sessionId = "s1",
            dialogueId = "d1",
            npcId = "merchant_alien",
            dialogue = org.oncraft.dialogue.model.Dialogue(
                id = "d1",
                startNodeId = "n1",
                nodes = mapOf(
                    "n1" to org.oncraft.dialogue.model.DialogueNode(
                        id = "n1",
                        speaker = "Merchant",
                        text = "Want to buy?",
                        choices = emptyList()
                    )
                )
            ),
            state = org.oncraft.dialogue.model.DialogueState(
                dialogueId = "d1",
                currentNodeId = "n1",
                visitedNodeIds = setOf("n1")
            )
        )
        assertEquals("merchant_alien", session.npcId)
    }
}
