package org.oncraft.content.validator

import org.oncraft.faction.model.Faction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FactionValidatorTest {

    private fun faction(
        id: String,
        hostileTo: List<String> = emptyList(),
        alliedTo: List<String> = emptyList()
    ): Faction = Faction(
        id = id,
        name = id.replaceFirstChar { it.uppercase() },
        hostileTo = hostileTo,
        alliedTo = alliedTo
    )

    private fun snapshot(factionIds: Set<String>): ContentSnapshot = ContentSnapshot(
        systemIds = emptySet(),
        planetIds = emptySet(),
        facilityIds = emptySet(),
        factionIds = factionIds,
        missionIds = emptySet(),
        blueprintIds = emptySet(),
        dialogueIds = emptySet()
    )

    @Test
    fun faction_without_relations_no_issues() {
        val report = FactionValidator().validate(
            listOf(faction("federation")),
            snapshot(setOf("federation"))
        )
        assertTrue(report.isValid)
        assertEquals(0, report.issues.size)
    }

    @Test
    fun valid_hostile_no_issues() {
        val report = FactionValidator().validate(
            listOf(faction("patrol", hostileTo = listOf("pirates"))),
            snapshot(setOf("patrol", "pirates"))
        )
        assertEquals(0, report.issues.size)
    }

    @Test
    fun broken_hostile_is_warning() {
        val report = FactionValidator().validate(
            listOf(faction("patrol", hostileTo = listOf("ghost"))),
            snapshot(setOf("patrol"))
        )
        assertEquals(1, report.warningCount)
        assertEquals("ghost", report.issues.first().value)
        assertEquals(null, report.issues.first().fix)
    }

    @Test
    fun broken_allied_is_warning() {
        val report = FactionValidator().validate(
            listOf(faction("traders", alliedTo = listOf("ghost"))),
            snapshot(setOf("traders"))
        )
        assertEquals(1, report.warningCount)
    }

    @Test
    fun self_hostile_is_warning() {
        val report = FactionValidator().validate(
            listOf(faction("pirates", hostileTo = listOf("pirates"))),
            snapshot(setOf("pirates"))
        )
        assertEquals(1, report.warningCount)
    }

    @Test
    fun self_allied_is_warning() {
        val report = FactionValidator().validate(
            listOf(faction("pirates", alliedTo = listOf("pirates"))),
            snapshot(setOf("pirates"))
        )
        assertEquals(1, report.warningCount)
    }

    @Test
    fun overlap_hostile_and_allied_is_warning() {
        val report = FactionValidator().validate(
            listOf(faction("patrol", hostileTo = listOf("pirates"), alliedTo = listOf("pirates"))),
            snapshot(setOf("patrol", "pirates"))
        )
        // 1 overlap warning, no other issues
        assertEquals(1, report.warningCount)
    }

    @Test
    fun multiple_broken_refs_accumulate() {
        val report = FactionValidator().validate(
            listOf(
                faction("patrol", hostileTo = listOf("ghost1")),
                faction("traders", alliedTo = listOf("ghost2"))
            ),
            snapshot(setOf("patrol", "traders"))
        )
        assertEquals(2, report.warningCount)
    }

    @Test
    fun empty_list_no_issues() {
        val report = FactionValidator().validate(emptyList(), snapshot(emptySet()))
        assertTrue(report.isValid)
        assertEquals(0, report.issues.size)
    }
}
