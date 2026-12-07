package org.oncraft.activity.engine

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityKind
import org.oncraft.activity.model.ActivitySource
import org.oncraft.activity.model.Condition
import org.oncraft.activity.model.ConditionType
import org.oncraft.activity.model.Step

class AuthorLineResolverTest {

    private fun activity(
        lines: Map<String, String>,
        customerLines: Map<String, String> = emptyMap(),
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
        authorLines = lines,
        customerLines = customerLines,
        source = ActivitySource.DIALOGUE,
    )

    // ---- resolve ----

    @Test
    fun `exact key wins over fallbacks`() {
        val a = activity(mapOf(
            "d3.truth.lied" to "exact",
            "d3.truth" to "mode-only",
            "d3" to "day-only",
        ))
        assertEquals("exact", AuthorLineResolver.resolve(a, 3, "truth", "lied"))
    }

    @Test
    fun `mode fallback when flag has no key`() {
        val a = activity(mapOf(
            "d3.truth" to "mode-only",
            "d3" to "day-only",
        ))
        assertEquals("mode-only", AuthorLineResolver.resolve(a, 3, "truth", "lied"))
    }

    @Test
    fun `flag fallback when mode has no key`() {
        val a = activity(mapOf(
            "d3.lied" to "flag-only",
            "d3" to "day-only",
        ))
        assertEquals("flag-only", AuthorLineResolver.resolve(a, 3, null, "lied"))
    }

    @Test
    fun `day fallback when nothing matches`() {
        val a = activity(mapOf("d3" to "day-only"))
        assertEquals("day-only", AuthorLineResolver.resolve(a, 3, "truth", "lied"))
    }

    @Test
    fun `null when day is zero`() {
        val a = activity(mapOf("d1" to "x"))
        assertNull(AuthorLineResolver.resolve(a, 0, "truth", "lied"))
    }

    @Test
    fun `null when activity has no lines`() {
        val a = activity(emptyMap())
        assertNull(AuthorLineResolver.resolve(a, 3, "truth", "lied"))
    }

    // ---- extractFlag ----

    @Test
    fun `extractFlag finds current day flag`() {
        val flags = setOf("corelib.day3.honest")
        assertEquals("honest", AuthorLineResolver.extractFlag(flags, 3))
    }

    @Test
    fun `extractFlag scans previous days when current missing`() {
        val flags = setOf("corelib.day2.lied")
        // Ищем для дня 3 — должен найти day2
        assertEquals("lied", AuthorLineResolver.extractFlag(flags, 3))
    }

    @Test
    fun `extractFlag ignores non-moral flags`() {
        val flags = setOf("corelib.day3.contact_plus", "corelib.day2.lied")
        // contact_plus — не honest/lied/silent, пропускаем → находим day2
        assertEquals("lied", AuthorLineResolver.extractFlag(flags, 3))
    }

    @Test
    fun `extractFlag returns null when no moral flags`() {
        val flags = setOf("corelib.day4.safe", "corelib.day5.submit")
        assertNull(AuthorLineResolver.extractFlag(flags, 5))
    }

    @Test
    fun `extractFlag uses latest day when multiple`() {
        val flags = setOf("corelib.day2.honest", "corelib.day3.lied")
        // Ищем для дня 5 — day3 свежее, чем day2
        assertEquals("lied", AuthorLineResolver.extractFlag(flags, 5))
    }
}
