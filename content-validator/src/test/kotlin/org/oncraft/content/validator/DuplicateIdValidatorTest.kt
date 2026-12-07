package org.oncraft.content.validator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse

class DuplicateIdValidatorTest {

    private val validator = DuplicateIdValidator()

    @Test
    fun empty_list_no_issues() {
        val report = validator.validate(emptyList<String>(), { it }, "test")
        assertTrue(report.isValid)
        assertEquals(0, report.issues.size)
    }

    @Test
    fun unique_ids_no_issues() {
        val report = validator.validate(listOf("a", "b", "c"), { it }, "test")
        assertTrue(report.isValid)
        assertEquals(0, report.issues.size)
    }

    @Test
    fun one_duplicate_pair() {
        val report = validator.validate(listOf("a", "b", "a"), { it }, "test")
        assertFalse(report.isValid)
        assertEquals(1, report.errorCount)
        assertEquals("test:a", report.issues.first().source)
        assertEquals("a", report.issues.first().value)
    }

    @Test
    fun duplicate_fix_is_skip_with_id() {
        val report = validator.validate(listOf("a", "a"), { it }, "test")
        val issue = report.issues.first()
        assertEquals(FixAction.SKIP, issue.fix?.action)
        assertEquals("a", issue.fix?.value)
    }

    @Test
    fun three_duplicates_produce_one_issue() {
        val report = validator.validate(listOf("a", "a", "a"), { it }, "test")
        assertEquals(1, report.errorCount)
        assertTrue(report.issues.first().message.contains("3 times"))
    }

    @Test
    fun multiple_duplicate_groups() {
        val report = validator.validate(listOf("a", "a", "b", "b"), { it }, "test")
        assertEquals(2, report.errorCount)
    }

    @Test
    fun works_with_data_class() {
        data class Item(val id: String, val name: String)
        val items = listOf(
            Item("i1", "first"),
            Item("i2", "second"),
            Item("i1", "duplicate")
        )
        val report = validator.validate(items, { it.id }, "item")
        assertEquals(1, report.errorCount)
        assertEquals("i1", report.issues.first().value)
    }

    @Test
    fun type_name_used_in_source() {
        val report = validator.validate(listOf("x", "x"), { it }, "mission")
        assertEquals("mission:x", report.issues.first().source)
    }
}
