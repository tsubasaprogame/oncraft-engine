package org.oncraft.quest.model

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TransitionTest {

    @Test
    fun `Transition with conditions`() {
        val cond = Condition("gold > 10")
        val transition = Transition(
            id = "t1",
            targetLocationId = "loc2",
            text = "Go if rich",
            conditions = listOf(cond)
        )
        assertEquals("t1", transition.id)
        assertEquals("loc2", transition.targetLocationId)
        assertEquals(1, transition.conditions.size)
        assertEquals("gold > 10", transition.conditions[0].expression)
    }

    @Test
    fun `Transition with actions by id`() {
        val transition = Transition(
            id = "t2",
            targetLocationId = "loc3",
            text = "Do stuff",
            actions = listOf("a1", "a2", "a3")
        )
        assertEquals(3, transition.actions.size)
        assertEquals("a1", transition.actions[0])
    }

    @Test
    fun `Transition hidden flag`() {
        val transition = Transition(
            id = "secret",
            targetLocationId = "hidden",
            text = "Secret path",
            hidden = true
        )
        assertTrue(transition.hidden)
    }

    @Test
    fun `Transition throws on blank id`() {
        val exception = assertThrows(IllegalArgumentException::class.java) {
            Transition("", "loc1", "text")
        }
        assertEquals("Transition id must not be blank", exception.message)
    }

    @Test
    fun `Transition throws on blank target`() {
        val exception = assertThrows(IllegalArgumentException::class.java) {
            Transition("t1", "", "text")
        }
        assertEquals("Target location id must not be blank", exception.message)
    }

    @Test
    fun `Transition throws on blank text`() {
        val exception = assertThrows(IllegalArgumentException::class.java) {
            Transition("t1", "loc1", "")
        }
        assertEquals("Transition text must not be blank", exception.message)
    }
}
