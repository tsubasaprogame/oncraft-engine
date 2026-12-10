package org.oncraft.content.validator

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityKind
import org.oncraft.activity.model.ActivitySource
import org.oncraft.activity.model.Condition
import org.oncraft.activity.model.ConditionType
import org.oncraft.activity.model.Step

/**
 * Проверка ссылок шагов на каталог картинок и на системы/facility.
 *
 * id взяты из реального контента: `corelib/screen_d0_prologue` есть
 * в `content/images/manifest.json`, `sol` — система, `earth_bar` — facility.
 */
class ActivityReferenceValidatorTest {

    private val imageIds = setOf(
        "corelib/screen_d0_prologue",
        "corelib/lost_signal",
    )
    private val systemIds = setOf("sol", "alpha_centauri")
    private val facilityIds = setOf("earth_bar", "earth_market")
    private val stationIds = setOf("earth_station")

    private fun activity(vararg steps: Step) = Activity(
        id = "detective_case",
        kind = ActivityKind.STORY,
        title = "Detective Case",
        steps = steps.toList(),
        source = ActivitySource.STATION,
    )

    private fun step(
        id: String,
        imageId: String? = null,
        locationId: String? = null,
        condition: Condition = Condition(type = ConditionType.CHOICE),
    ) = Step(
        id = id,
        condition = condition,
        imageId = imageId,
        locationId = locationId,
    )

    private fun issues(act: Activity) = ActivityReferenceValidator.validate(
        activities = listOf(act),
        knownImageIds = imageIds,
        knownSystemIds = systemIds,
        knownFacilityIds = facilityIds,
        knownStationIds = stationIds,
    )

    private fun errors(act: Activity) = issues(act).filter { it.severity == Severity.ERROR }

    @Test
    fun `known image and location references pass`() {
        val act = activity(
            step(
                id = "intro",
                imageId = "corelib/screen_d0_prologue",
                locationId = "system:sol",
            ),
            step(
                id = "bar",
                imageId = "corelib/lost_signal",
                locationId = "facility:earth_bar",
            ),
        )

        assertTrue(errors(act).isEmpty(), errors(act).joinToString { it.message })
    }

    @Test
    fun `station id is a valid scene location`() {
        // В контенте есть facility:earth_station: это StationLocation, а не
        // facility для входа. Step.locationId — сценическая локация, поэтому
        // станция допустима и не должна давать ERROR.
        val act = activity(step(id = "crime_scene", locationId = "facility:earth_station"))

        assertTrue(errors(act).isEmpty(), errors(act).joinToString { it.message })
    }

    @Test
    fun `check location accepts a real system`() {
        val act = activity(
            step(
                id = "wait",
                condition = Condition(
                    type = ConditionType.CHECK_LOCATION,
                    locationId = "system:sol",
                ),
            ),
        )

        assertTrue(errors(act).isEmpty(), errors(act).joinToString { it.message })
    }

    @Test
    fun `check location rejects a station because the runtime cannot match it`() {
        val act = activity(
            step(
                id = "wait",
                condition = Condition(
                    type = ConditionType.CHECK_LOCATION,
                    locationId = "facility:earth_station",
                ),
            ),
        )

        val issue = errors(act).single()
        assertEquals("step.wait.condition.locationId", issue.field)
        assertTrue(issue.message.contains("не совпадёт"), issue.message)
    }

    @Test
    fun `check location without a location never fires`() {
        val act = activity(
            step(
                id = "wait",
                condition = Condition(type = ConditionType.CHECK_LOCATION),
            ),
        )

        assertEquals(1, errors(act).size)
    }

    @Test
    fun `blank and absent ids are allowed`() {
        val act = activity(
            step(id = "empty", imageId = "", locationId = ""),
            step(id = "blank", imageId = "   ", locationId = "  "),
            step(id = "absent"),
        )

        assertTrue(errors(act).isEmpty(), errors(act).joinToString { it.message })
    }

    @Test
    fun `unknown image id is an error with activity step and field`() {
        val act = activity(step(id = "intro", imageId = "corelib/ghost"))

        val issue = errors(act).single()
        assertEquals(Severity.ERROR, issue.severity)
        assertEquals("activity:detective_case", issue.source)
        assertEquals("step.intro.imageId", issue.field)
        assertEquals("corelib/ghost", issue.value)
        assertTrue(issue.message.contains("corelib/ghost"))
    }

    @Test
    fun `unknown system location is an error`() {
        val act = activity(step(id = "travel", locationId = "system:unknown"))

        val issue = errors(act).single()
        assertEquals("activity:detective_case", issue.source)
        assertEquals("step.travel.locationId", issue.field)
        assertEquals("system:unknown", issue.value)
        assertTrue(issue.message.contains("system:unknown"))
    }

    @Test
    fun `unknown facility location is an error`() {
        val act = activity(step(id = "visit", locationId = "facility:unknown"))

        val issue = errors(act).single()
        assertEquals("step.visit.locationId", issue.field)
        assertEquals("facility:unknown", issue.value)
        assertTrue(issue.message.contains("facility:unknown"))
    }

    @Test
    fun `location without supported prefix is an error`() {
        val act = activity(step(id = "visit", locationId = "earth_bar"))

        val issue = errors(act).single()
        assertEquals("step.visit.locationId", issue.field)
        assertTrue(issue.message.contains("system:<id>"))
        assertTrue(issue.message.contains("facility:<id>"))
    }

    @Test
    fun `every broken reference is reported separately`() {
        val act = activity(
            step(
                id = "intro",
                imageId = "corelib/ghost",
                locationId = "facility:unknown",
            ),
        )

        assertEquals(2, errors(act).size)
    }
}
