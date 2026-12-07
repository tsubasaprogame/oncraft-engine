package org.oncraft.dialogue.model

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class DialogueScopeTest {

    @Test
    fun all_values_present() {
        val expectedValues = listOf("ONLY_ME", "PLAYERS_IN_ZONE", "PLAYERS_IN_SYSTEM", "ALL_PLAYERS", "PARTY")
        val actualValues = DialogueScope.values().map { it.name }
        assertEquals(expectedValues.size, actualValues.size)
        expectedValues.forEach { assertTrue(actualValues.contains(it), "Missing: $it") }
    }

    @Test
    fun only_me_default() {
        assertEquals("ONLY_ME", DialogueScope.ONLY_ME.name)
    }

    @Test
    fun value_of_works() {
        assertEquals(DialogueScope.ONLY_ME, DialogueScope.valueOf("ONLY_ME"))
        assertEquals(DialogueScope.PLAYERS_IN_ZONE, DialogueScope.valueOf("PLAYERS_IN_ZONE"))
        assertEquals(DialogueScope.PLAYERS_IN_SYSTEM, DialogueScope.valueOf("PLAYERS_IN_SYSTEM"))
        assertEquals(DialogueScope.ALL_PLAYERS, DialogueScope.valueOf("ALL_PLAYERS"))
        assertEquals(DialogueScope.PARTY, DialogueScope.valueOf("PARTY"))
    }

    @Test
    fun to_string_returns_name() {
        assertEquals("ONLY_ME", DialogueScope.ONLY_ME.toString())
        assertEquals("ALL_PLAYERS", DialogueScope.ALL_PLAYERS.toString())
    }
}
