package org.oncraft.content.validator

import org.oncraft.mission.model.Mission
import org.oncraft.mission.model.MissionObjective
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse

class MissionValidatorTest {

    private fun mission(
        id: String = "m1",
        systemId: String = "sol",
        planetId: String = "",
        facilityId: String = ""
    ): Mission = Mission(
        id = id,
        title = "Test",
        description = "",
        giverSystemId = systemId,
        giverPlanetId = planetId,
        giverFacilityId = facilityId,
        objectives = listOf(
            MissionObjective.VisitSystem(id = "o1", description = "", systemId = "sol")
        )
    )

    private fun snapshot(
        systems: Set<String> = setOf("sol"),
        planets: Set<String> = emptySet(),
        facilities: Set<String> = emptySet()
    ): ContentSnapshot = ContentSnapshot(
        systemIds = systems,
        planetIds = planets,
        facilityIds = facilities,
        factionIds = emptySet(),
        missionIds = emptySet(),
        blueprintIds = emptySet(),
        dialogueIds = emptySet()
    )

    @Test
    fun valid_mission_has_no_issues() {
        val report = MissionValidator().validate(
            listOf(mission(systemId = "sol")),
            snapshot(systems = setOf("sol"))
        )
        assertTrue(report.isValid)
        assertEquals(0, report.errorCount)
        assertEquals(0, report.warningCount)
    }

    @Test
    fun missing_system_is_error() {
        val report = MissionValidator().validate(
            listOf(mission(systemId = "nowhere")),
            snapshot(systems = setOf("sol"))
        )
        assertFalse(report.isValid)
        assertEquals(1, report.errorCount)
    }

    @Test
    fun missing_planet_is_warning_with_set_null_fix() {
        val report = MissionValidator().validate(
            listOf(mission(systemId = "sol", planetId = "mars")),
            snapshot(systems = setOf("sol"), planets = setOf("earth"))
        )
        assertTrue(report.isValid)
        assertEquals(1, report.warningCount)
        val issue = report.issues.first()
        assertEquals(FixAction.SET_NULL, issue.fix?.action)
    }

    @Test
    fun missing_facility_is_warning() {
        val report = MissionValidator().validate(
            listOf(mission(systemId = "sol", facilityId = "bar")),
            snapshot(systems = setOf("sol"), facilities = setOf("market"))
        )
        assertTrue(report.isValid)
        assertEquals(1, report.warningCount)
    }

    @Test
    fun empty_giver_is_warning() {
        val report = MissionValidator().validate(
            listOf(mission(systemId = "", planetId = "", facilityId = "")),
            snapshot()
        )
        assertTrue(report.isValid)
        assertEquals(1, report.warningCount)
    }

    @Test
    fun valid_planet_and_facility_no_warnings() {
        val report = MissionValidator().validate(
            listOf(mission(systemId = "sol", planetId = "earth", facilityId = "spaceport")),
            snapshot(
                systems = setOf("sol"),
                planets = setOf("earth"),
                facilities = setOf("spaceport")
            )
        )
        assertTrue(report.isValid)
        assertEquals(0, report.warningCount)
    }

    @Test
    fun multiple_missions_accumulate_issues() {
        val report = MissionValidator().validate(
            listOf(
                mission(id = "m1", systemId = "nowhere"),
                mission(id = "m2", systemId = "sol")
            ),
            snapshot(systems = setOf("sol"))
        )
        assertEquals(1, report.errorCount)
    }
}
