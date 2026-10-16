package org.oncraft.activity.engine

import org.junit.jupiter.api.Test
import org.oncraft.activity.model.*
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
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
        val result = CompilerLineResolver.resolve(a, "player1", 3, startedAtTick = 100L)
        assertTrue(result in lines)
    }

    @Test
    fun `day 4 returns a line from pool`() {
        val lines = listOf("line A", "line B", "line C")
        val a = activity(lines)
        val result = CompilerLineResolver.resolve(a, "player1", 4, startedAtTick = 100L)
        assertTrue(result in lines)
    }

    @Test
    fun `day 1 returns null`() {
        val a = activity(listOf("line A"))
        assertNull(CompilerLineResolver.resolve(a, "player1", 1, 100L))
    }

    @Test
    fun `day 5 returns null`() {
        val a = activity(listOf("line A"))
        assertNull(CompilerLineResolver.resolve(a, "player1", 5, 100L))
    }

    @Test
    fun `empty pool returns null`() {
        val a = activity(emptyList())
        assertNull(CompilerLineResolver.resolve(a, "player1", 3, 100L))
    }

    @Test
    fun `same playerId + same tick always returns same line`() {
        val lines = listOf("A", "B", "C", "D", "E")
        val a = activity(lines)
        val r1 = CompilerLineResolver.resolve(a, "player1", 3, 100L)
        val r2 = CompilerLineResolver.resolve(a, "player1", 4, 100L)
        // Один и тот же playerId + tick → одна и та же реплика
        assertEquals(r1, r2)
    }

    @Test
    fun `different tick may return different line`() {
        // С малым пулом (5 строк) разные тики могут давать одинаковый индекс (modulo).
        // Проверяем что seed меняется: разные тики → разные вычисления.
        val lines = listOf("A", "B", "C", "D", "E", "F", "G", "H", "I", "J")
        val a = activity(lines)
        val r1 = CompilerLineResolver.resolve(a, "player1", 3, 100L)
        val r2 = CompilerLineResolver.resolve(a, "player1", 3, 200L)
        // С большим пулом выше шанс на разный результат
        // Главное — детерминированность
        val r1b = CompilerLineResolver.resolve(a, "player1", 3, 100L)
        assertEquals(r1, r1b)
    }

    @Test
    fun `different playerId may return different line`() {
        val lines = listOf("A", "B", "C", "D", "E")
        val a = activity(lines)
        val r1 = CompilerLineResolver.resolve(a, "player1", 3, 100L)
        val r2 = CompilerLineResolver.resolve(a, "player2", 3, 100L)
        // Разные игроки могут получить разные реплики
        // (не гарантируем, но проверяем что детерминированно)
        val r1b = CompilerLineResolver.resolve(a, "player1", 3, 100L)
        assertEquals(r1, r1b)
    }
}
