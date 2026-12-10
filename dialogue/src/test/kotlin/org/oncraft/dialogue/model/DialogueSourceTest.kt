package org.oncraft.dialogue.model

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class DialogueSourceTest {

    @Test
    fun all_values_present() {
        val expectedValues = listOf("NPC", "FACTION", "SHIP_COMPUTER", "NARRATOR", "DIRECTOR", "SCANNER", "SYSTEM", "CUSTOM")
        val actualValues = DialogueSource.values().map { it.name }
        assertEquals(expectedValues.size, actualValues.size)
        expectedValues.forEach { assertTrue(actualValues.contains(it), "Missing: $it") }
    }

    @Test
    fun npc_default() {
        assertEquals("NPC", DialogueSource.NPC.name)
    }

    @Test
    fun value_of_works() {
        assertEquals(DialogueSource.NPC, DialogueSource.valueOf("NPC"))
        assertEquals(DialogueSource.FACTION, DialogueSource.valueOf("FACTION"))
        assertEquals(DialogueSource.SHIP_COMPUTER, DialogueSource.valueOf("SHIP_COMPUTER"))
        assertEquals(DialogueSource.NARRATOR, DialogueSource.valueOf("NARRATOR"))
        assertEquals(DialogueSource.DIRECTOR, DialogueSource.valueOf("DIRECTOR"))
        assertEquals(DialogueSource.SCANNER, DialogueSource.valueOf("SCANNER"))
        assertEquals(DialogueSource.SYSTEM, DialogueSource.valueOf("SYSTEM"))
        assertEquals(DialogueSource.CUSTOM, DialogueSource.valueOf("CUSTOM"))
    }

    @Test
    fun to_string_returns_name() {
        assertEquals("NPC", DialogueSource.NPC.toString())
        assertEquals("FACTION", DialogueSource.FACTION.toString())
    }
}
