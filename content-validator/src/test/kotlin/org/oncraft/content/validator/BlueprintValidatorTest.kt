package org.oncraft.content.validator

import org.oncraft.blueprint.model.BlueprintKind
import org.oncraft.blueprint.model.EntityBlueprint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BlueprintValidatorTest {

    private fun bp(
        id: String = "test_bp",
        faction: String? = null,
        kind: BlueprintKind = BlueprintKind.NPC
    ): EntityBlueprint = EntityBlueprint(
        id = id,
        kind = kind,
        faction = faction
    )

    private fun snapshot(factions: Set<String> = emptySet()): ContentSnapshot =
        ContentSnapshot(
            systemIds = emptySet(),
            planetIds = emptySet(),
            facilityIds = emptySet(),
            factionIds = factions,
            missionIds = emptySet(),
            blueprintIds = emptySet(),
            dialogueIds = emptySet()
        )

    @Test
    fun blueprint_without_faction_no_issues() {
        val report = BlueprintValidator().validate(listOf(bp(faction = null)), snapshot())
        assertTrue(report.isValid)
        assertEquals(0, report.issues.size)
    }

    @Test
    fun blueprint_with_empty_faction_no_issues() {
        val report = BlueprintValidator().validate(listOf(bp(faction = "")), snapshot())
        assertTrue(report.isValid)
        assertEquals(0, report.issues.size)
    }

    @Test
    fun valid_faction_no_issues() {
        val report = BlueprintValidator().validate(
            listOf(bp(faction = "federation")),
            snapshot(factions = setOf("federation", "pirates"))
        )
        assertTrue(report.isValid)
        assertEquals(0, report.issues.size)
    }

    @Test
    fun missing_faction_is_warning_with_set_null() {
        val report = BlueprintValidator().validate(
            listOf(bp(faction = "unknown")),
            snapshot(factions = setOf("federation"))
        )
        assertTrue(report.isValid)
        assertEquals(1, report.warningCount)
        val issue = report.issues.first()
        assertEquals(Severity.WARNING, issue.severity)
        assertEquals(FixAction.SET_NULL, issue.fix?.action)
        assertEquals("unknown", issue.value)
    }

    @Test
    fun multiple_blueprints_accumulate() {
        val report = BlueprintValidator().validate(
            listOf(
                bp(id = "bp1", faction = "unknown1"),
                bp(id = "bp2", faction = "unknown2"),
                bp(id = "bp3", faction = "federation")
            ),
            snapshot(factions = setOf("federation"))
        )
        assertEquals(2, report.warningCount)
    }

    @Test
    fun empty_blueprint_list_no_issues() {
        val report = BlueprintValidator().validate(emptyList(), snapshot())
        assertTrue(report.isValid)
        assertEquals(0, report.issues.size)
    }
}
