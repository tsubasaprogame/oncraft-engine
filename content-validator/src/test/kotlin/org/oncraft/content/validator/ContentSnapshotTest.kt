package org.oncraft.content.validator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse

class ContentSnapshotTest {

    @Test
    fun empty_snapshot_has_no_ids() {
        val s = ContentSnapshot.EMPTY
        assertTrue(s.systemIds.isEmpty())
        assertTrue(s.planetIds.isEmpty())
        assertTrue(s.factionIds.isEmpty())
    }

    @Test
    fun snapshot_with_ids() {
        val s = ContentSnapshot(
            systemIds = setOf("sol", "alpha_centauri"),
            planetIds = setOf("earth", "mars"),
            facilityIds = emptySet(),
            factionIds = setOf("federation"),
            missionIds = emptySet(),
            blueprintIds = emptySet(),
            dialogueIds = emptySet()
        )
        assertEquals(2, s.systemIds.size)
        assertEquals(2, s.planetIds.size)
        assertTrue(s.systemIds.contains("sol"))
    }

    @Test
    fun empty_report_is_valid() {
        val r = ValidationReport.EMPTY
        assertTrue(r.isValid)
        assertEquals(0, r.errorCount)
        assertEquals(0, r.warningCount)
    }

    @Test
    fun report_with_error_is_invalid() {
        val issue = ValidationIssue(
            severity = Severity.ERROR,
            source = "mission:test",
            field = "giverSystemId",
            value = "nonexistent",
            message = "System 'nonexistent' not found"
        )
        val r = ValidationReport(listOf(issue))
        assertFalse(r.isValid)
        assertEquals(1, r.errorCount)
        assertEquals(0, r.warningCount)
    }

    @Test
    fun report_with_warning_is_valid() {
        val issue = ValidationIssue(
            severity = Severity.WARNING,
            source = "planet:earth",
            field = "population",
            value = "0",
            message = "HABITABLE but population=0"
        )
        val r = ValidationReport(listOf(issue))
        assertTrue(r.isValid)
        assertEquals(0, r.errorCount)
        assertEquals(1, r.warningCount)
    }

    @Test
    fun fix_hint_with_replace() {
        val hint = FixHint(
            field = "fuelCost",
            action = FixAction.REPLACE,
            value = 1
        )
        assertEquals("fuelCost", hint.field)
        assertEquals(FixAction.REPLACE, hint.action)
        assertEquals(1, hint.value)
    }

    @Test
    fun fix_hint_with_null() {
        val hint = FixHint(
            field = "giverPlanetId",
            action = FixAction.SET_NULL
        )
        assertEquals(FixAction.SET_NULL, hint.action)
        assertEquals(null, hint.value)
    }
}
