package org.oncraft.dialogue.engine

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class DialogueContextTest {

    @Test
    fun default_context_is_empty() {
        val ctx = DialogueContext.EMPTY
        assertEquals(0, ctx.credits)
        assertTrue(ctx.items.isEmpty())
        assertTrue(ctx.reputation.isEmpty())
        assertTrue(ctx.completedDialogueIds.isEmpty())
        assertTrue(ctx.flags.isEmpty())
        assertTrue(ctx.systemsUnlocked.isEmpty())
    }

    @Test
    fun custom_context_with_values() {
        val ctx = DialogueContext(
            credits = 1000,
            items = mapOf("item1" to 5),
            reputation = mapOf("faction1" to 50),
            completedDialogueIds = setOf("dialogue1"),
            flags = mapOf("flag1" to true),
            systemsUnlocked = setOf("sol")
        )
        assertEquals(1000, ctx.credits)
        assertEquals(5, ctx.items["item1"])
        assertEquals(50, ctx.reputation["faction1"])
        assertTrue(ctx.completedDialogueIds.contains("dialogue1"))
        assertTrue(ctx.flags.containsValue(true))
        assertTrue(ctx.systemsUnlocked.contains("sol"))
    }

    @Test
    fun copy_creates_new_context() {
        val ctx1 = DialogueContext(credits = 100)
        val ctx2 = ctx1.copy(credits = 200)
        assertEquals(100, ctx1.credits)
        assertEquals(200, ctx2.credits)
    }
}
