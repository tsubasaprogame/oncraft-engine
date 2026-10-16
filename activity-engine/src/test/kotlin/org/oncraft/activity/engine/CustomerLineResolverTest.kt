package org.oncraft.activity.engine

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityKind
import org.oncraft.activity.model.ActivitySource
import org.oncraft.activity.model.Condition
import org.oncraft.activity.model.ConditionType
import org.oncraft.activity.model.Step

class CustomerLineResolverTest {

    private fun activity(
        lines: Map<String, String>,
        authorLines: Map<String, String> = emptyMap(),
    ) = Activity(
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
        authorLines = authorLines,
        customerLines = lines,
        source = ActivitySource.DIALOGUE,
    )

    // ---- resolve (context-based, 3 keys) ----

    @Test
    fun `exact context key wins over fallbacks`() {
        val a = activity(mapOf(
            "d5.alloc" to "alloc-msg",
            "d5.default" to "default-msg",
            "d5" to "day-msg",
        ))
        assertEquals("alloc-msg", CustomerLineResolver.resolve(a, 5, "alloc"))
    }

    @Test
    fun `default fallback when context has no key`() {
        val a = activity(mapOf(
            "d5.default" to "default-msg",
            "d5" to "day-msg",
        ))
        assertEquals("default-msg", CustomerLineResolver.resolve(a, 5, "submit"))
    }

    @Test
    fun `day fallback when nothing matches`() {
        val a = activity(mapOf("d5" to "day-msg"))
        assertEquals("day-msg", CustomerLineResolver.resolve(a, 5, "unknown"))
    }

    @Test
    fun `null when day is zero`() {
        val a = activity(mapOf("d1" to "x"))
        assertNull(CustomerLineResolver.resolve(a, 0, "alloc"))
    }

    @Test
    fun `null when activity has no lines`() {
        val a = activity(emptyMap())
        assertNull(CustomerLineResolver.resolve(a, 5, "alloc"))
    }

    @Test
    fun `null context returns fallback keys`() {
        val a = activity(mapOf("d3" to "no-context"))
        assertEquals("no-context", CustomerLineResolver.resolve(a, 3, null))
    }

    // ---- extractContext (non-moral flags, day-1 scan) ----

    @Test
    fun `extractContext finds non-moral flag from previous day`() {
        val flags = setOf("corelib.day4.alloc")
        assertEquals("alloc", CustomerLineResolver.extractContext(flags, 5))
    }

    @Test
    fun `extractContext ignores moral flags`() {
        val flags = setOf("corelib.day2.lied", "corelib.day3.honest")
        // honest/lied — моральные, пропускаем → null
        assertNull(CustomerLineResolver.extractContext(flags, 5))
    }

    @Test
    fun `extractContext scans day-1 and earlier`() {
        val flags = setOf("corelib.day2.contact_plus")
        // Для дня 3 → смотрим day 2 → contact_plus
        assertEquals("contact_plus", CustomerLineResolver.extractContext(flags, 3))
    }

    @Test
    fun `extractContext picks last sorted candidate`() {
        val flags = setOf("corelib.day4.alloc", "corelib.day4.safe")
        // safe и alloc — оба не-моральные, сортировка: alloc < safe → берём safe
        assertEquals("safe", CustomerLineResolver.extractContext(flags, 5))
    }

    @Test
    fun `extractContext returns null when no non-moral flags`() {
        val flags = setOf("corelib.day2.lied")
        assertNull(CustomerLineResolver.extractContext(flags, 3))
    }
}
