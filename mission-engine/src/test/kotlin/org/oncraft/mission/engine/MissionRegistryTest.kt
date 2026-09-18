package org.oncraft.mission.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.mission.model.Mission

class MissionRegistryTest {

    @Test
    fun register_and_get() {
        val registry = MissionRegistry()
        val mission = Mission(
            id = "m1",
            title = "Test",
            objectives = listOf(
                org.oncraft.mission.model.MissionObjective.VisitSystem("o1", "Visit", "s1")
            )
        )
        registry.register(mission)
        assertEquals(mission, registry.get("m1"))
    }

    @Test
    fun require_returns_failure_for_unknown() {
        val registry = MissionRegistry()
        val result = registry.require("unknown")
        assertTrue(result is org.oncraft.core.errors.Result.Failure)
    }

    @Test
    fun byGiver_filters_by_system_planet_facility() {
        val registry = MissionRegistry()
        registry.register(Mission(
            id = "m1",
            title = "System A",
            giverSystemId = "sysA",
            giverPlanetId = "planetA",
            giverFacilityId = "facA",
            objectives = listOf(
                org.oncraft.mission.model.MissionObjective.VisitSystem("o1", "Visit", "s1")
            )
        ))
        registry.register(Mission(
            id = "m2",
            title = "System B",
            giverSystemId = "sysB",
            giverPlanetId = "planetB",
            giverFacilityId = "facB",
            objectives = listOf(
                org.oncraft.mission.model.MissionObjective.VisitSystem("o1", "Visit", "s1")
            )
        ))
        val result = registry.byGiver("sysA", "planetA", "facA")
        assertEquals(1, result.size)
        assertEquals("m1", result[0].id)
    }

    @Test
    fun all_returns_all_registered() {
        val registry = MissionRegistry()
        registry.register(Mission(
            id = "m1",
            title = "Test1",
            objectives = listOf(
                org.oncraft.mission.model.MissionObjective.VisitSystem("o1", "Visit", "s1")
            )
        ))
        registry.register(Mission(
            id = "m2",
            title = "Test2",
            objectives = listOf(
                org.oncraft.mission.model.MissionObjective.VisitSystem("o1", "Visit", "s1")
            )
        ))
        assertEquals(2, registry.all().size)
    }

    @Test
    fun size_returns_count() {
        val registry = MissionRegistry()
        assertEquals(0, registry.size())
        registry.register(Mission(
            id = "m1",
            title = "Test",
            objectives = listOf(
                org.oncraft.mission.model.MissionObjective.VisitSystem("o1", "Visit", "s1")
            )
        ))
        assertEquals(1, registry.size())
    }

    @Test
    fun clear_removes_all() {
        val registry = MissionRegistry()
        registry.register(Mission(
            id = "m1",
            title = "Test",
            objectives = listOf(
                org.oncraft.mission.model.MissionObjective.VisitSystem("o1", "Visit", "s1")
            )
        ))
        registry.clear()
        assertEquals(0, registry.size())
        assertTrue(registry.all().isEmpty())
    }
}
