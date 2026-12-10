package org.oncraft.dialogue.model

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class DialogueModeTest {

    @Test
    fun all_values_present() {
        val expectedValues = listOf("PAUSE", "OVERLAY", "QUEUE", "BLOCKING")
        val actualValues = DialogueMode.values().map { it.name }
        assertEquals(expectedValues.size, actualValues.size)
        expectedValues.forEach { assertTrue(actualValues.contains(it), "Missing: $it") }
    }

    @Test
    fun pause_default() {
        assertEquals("PAUSE", DialogueMode.PAUSE.name)
    }

    @Test
    fun value_of_works() {
        assertEquals(DialogueMode.PAUSE, DialogueMode.valueOf("PAUSE"))
        assertEquals(DialogueMode.OVERLAY, DialogueMode.valueOf("OVERLAY"))
        assertEquals(DialogueMode.QUEUE, DialogueMode.valueOf("QUEUE"))
        assertEquals(DialogueMode.BLOCKING, DialogueMode.valueOf("BLOCKING"))
    }

    @Test
    fun to_string_returns_name() {
        assertEquals("PAUSE", DialogueMode.PAUSE.toString())
        assertEquals("BLOCKING", DialogueMode.BLOCKING.toString())
    }
}
