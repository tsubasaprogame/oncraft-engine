package org.oncraft.mission.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class MissionTest {

    @Test
    fun creation_with_required_fields() {
        val mission = Mission(
            id = "test_mission",
            title = "Test Mission",
            objectives = listOf(
                MissionObjective.VisitSystem(
                    id = "obj1",
                    description = "Visit system",
                    systemId = "alpha_centauri"
                )
            )
        )
        assertEquals("test_mission", mission.id)
        assertEquals("Test Mission", mission.title)
        assertEquals(1, mission.objectiveCount)
    }

    @Test
    fun blank_id_throws() {
        assertThrows<IllegalArgumentException> {
            Mission(id = "", title = "Title", objectives = emptyList())
        }
    }

    @Test
    fun blank_id_throws_whitespace() {
        assertThrows<IllegalArgumentException> {
            Mission(id = "   ", title = "Title", objectives = emptyList())
        }
    }

    @Test
    fun blank_title_throws() {
        assertThrows<IllegalArgumentException> {
            Mission(id = "ok", title = "", objectives = emptyList())
        }
    }

    @Test
    fun blank_title_throws_whitespace() {
        assertThrows<IllegalArgumentException> {
            Mission(id = "ok", title = "  ", objectives = emptyList())
        }
    }

    @Test
    fun empty_objectives_throws() {
        assertThrows<IllegalArgumentException> {
            Mission(id = "ok", title = "Title", objectives = emptyList())
        }
    }

    @Test
    fun returnToGiver_default_true() {
        val mission = Mission(
            id = "test",
            title = "Test",
            objectives = listOf(
                MissionObjective.VisitSystem(
                    id = "obj1",
                    description = "Visit",
                    systemId = "sys"
                )
            )
        )
        assertTrue(mission.returnToGiver)
    }

    @Test
    fun objectiveCount_returns_size() {
        val objectives = listOf(
            MissionObjective.VisitSystem("o1", "d1", "s1"),
            MissionObjective.VisitSystem("o2", "d2", "s2"),
            MissionObjective.VisitSystem("o3", "d3", "s3")
        )
        val mission = Mission(id = "test", title = "Test", objectives = objectives)
        assertEquals(3, mission.objectiveCount)
    }

    @Test
    fun full_construction_with_all_fields() {
        val reward = MissionReward(credits = 100L, items = listOf("item1"), reputation = mapOf("faction1" to 5))
        val mission = Mission(
            id = "delivery_1",
            title = "Cargo Delivery",
            description = "Deliver cargo",
            giverSystemId = "alpha_centauri",
            giverPlanetId = "alpha_cen_ii",
            giverFacilityId = "station_1",
            prerequisites = emptyList(),
            objectives = listOf(
                MissionObjective.VisitSystem("obj1", "Go to system", "beta_centauri")
            ),
            reward = reward,
            returnToGiver = false
        )
        assertEquals("delivery_1", mission.id)
        assertEquals("Cargo Delivery", mission.title)
        assertEquals("Deliver cargo", mission.description)
        assertEquals(100L, mission.reward.credits)
        assertEquals(false, mission.returnToGiver)
    }

    @Test
    fun repeatable_default_false() {
        val mission = Mission(
            id = "test",
            title = "Test",
            objectives = listOf(MissionObjective.VisitSystem("o1", "d", "s"))
        )
        assertFalse(mission.repeatable)
    }

    @Test
    fun isContract_true_when_repeatable() {
        val mission = Mission(
            id = "contract",
            title = "Contract",
            repeatable = true,
            objectives = listOf(MissionObjective.VisitSystem("o1", "d", "s"))
        )
        assertTrue(mission.isContract)
    }

    @Test
    fun isStory_true_when_not_repeatable() {
        val mission = Mission(
            id = "story",
            title = "Story",
            repeatable = false,
            objectives = listOf(MissionObjective.VisitSystem("o1", "d", "s"))
        )
        assertTrue(mission.isStory)
    }
}
