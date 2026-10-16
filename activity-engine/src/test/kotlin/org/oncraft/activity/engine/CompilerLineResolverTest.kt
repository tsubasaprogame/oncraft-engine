package org.oncraft.activity.engine

import org.junit.jupiter.api.Test
import org.oncraft.activity.model.*
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CompilerLineResolverTest {

    private fun activity(compilerLines: List<String>) = Activity(
        id = "test",
        kind = ActivityKind.STORY,
        title = "Test",
        description = "",
        steps = listOf(
            Step(
                id = "dummy",
                condition = Condition(ConditionType.CHOICE),
            ),
        ),
        authorLines = emptyMap(),
        customerLines = emptyMap(),
        compilerLines = compilerLines,
        source = ActivitySource.DIALOGUE,
    )

    @Test
    fun `day 3 returns a line from pool`() {
        val lines = listOf("line A", "line B", "line C")
        val a = activity(lines)
        val result = CompilerLineResolver.resolve(a, "player1", 3)
        assertTrue(result in lines)
    }

    @Test
    fun `day 4 returns a line from pool`() {
        val lines = listOf("line A", "line B", "line C")
        val a = activity(lines)
        val result = CompilerLineResolver.resolve(a, "player1", 4)
        assertTrue(result in lines)
    }

    @Test
    fun `day 1 returns null`() {
        val a = activity(listOf("line A"))
        assertNull(CompilerLineResolver.resolve(a, "player1", 1))
    }

    @Test
    fun `day 5 returns null`() {
        val a = activity(listOf("line A"))
        assertNull(CompilerLineResolver.resolve(a, "player1", 5))
    }

    @Test
    fun `empty pool returns null`() {
        val a = activity(emptyList())
        assertNull(CompilerLineResolver.resolve(a, "player1", 3))
    }

    @Test
    fun `same playerId always returns same line`() {
        val lines = listOf("A", "B", "C", "D", "E")
        val a = activity(lines)
        val r1 = CompilerLineResolver.resolve(a, "player1", 3)
        val r2 = CompilerLineResolver.resolve(a, "player1", 4)
        // Один и тот же playerId → одна и та же реплика
        assertEquals(r1, r2)
    }

    @Test
    fun `different playerId may return different line`() {
        val lines = listOf("A", "B", "C", "D", "E")
        val a = activity(lines)
        val r1 = CompilerLineResolver.resolve(a, "player1", 3)
        val r2 = CompilerLineResolver.resolve(a, "player2", 3)
        // Разные игроки могут получить разные реплики
        // (не гарантируем, но проверяем что детерминированно)
        val r1b = CompilerLineResolver.resolve(a, "player1", 3)
        assertEquals(r1, r1b)
    }
}
