package org.oncraft.quest.model

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class QuestSerializationTest {

    private val sampleQuest = Quest(
        id = "q1",
        title = "Test Quest",
        version = "1.0",
        startLocationId = "loc1",
        parameters = listOf(
            Parameter("gold", ParameterType.NUMBER, 0, critical = false, minValue = 0.0, maxValue = 100.0),
            Parameter("hasKey", ParameterType.BOOLEAN, false)
        ),
        locations = mapOf(
            "loc1" to Location(
                id = "loc1",
                title = "Start",
                text = "You are at the start.",
                transitions = listOf(
                    Transition(
                        id = "t1",
                        targetLocationId = "loc2",
                        text = "Go to loc2",
                        conditions = emptyList(),
                        actions = listOf("a1")
                    )
                )
            ),
            "loc2" to Location(
                id = "loc2",
                title = "End",
                text = "You reached the end.",
                transitions = emptyList(),
                terminal = true
            )
        ),
        actions = mapOf("a1" to "Add gold")
    )

    @Test
    fun `Quest has valid structure`() {
        assertEquals("q1", sampleQuest.id)
        assertEquals("Test Quest", sampleQuest.title)
        assertEquals(2, sampleQuest.parameters.size)
        assertEquals(2, sampleQuest.locations.size)
        assertEquals(1, sampleQuest.locations["loc1"]!!.transitions.size)
    }

    @Test
    fun `Quest parameters have correct types`() {
        val gold = sampleQuest.parameters[0]
        assertEquals(ParameterType.NUMBER, gold.type)
        assertEquals(0, gold.initialValue)
        assertFalse(gold.critical)

        val hasKey = sampleQuest.parameters[1]
        assertEquals(ParameterType.BOOLEAN, hasKey.type)
        assertEquals(false, hasKey.initialValue)
    }

    @Test
    fun `Quest location transitions have actions by id`() {
        val transitions = sampleQuest.locations["loc1"]!!.transitions
        assertEquals(1, transitions.size)
        assertEquals("a1", transitions[0].actions[0])
        assertFalse(transitions[0].hidden)
    }
}
