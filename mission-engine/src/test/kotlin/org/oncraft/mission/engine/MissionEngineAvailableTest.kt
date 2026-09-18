package org.oncraft.mission.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.mission.model.Mission

class MissionEngineAvailableTest {

    @Test
    fun availableAt_returns_missions_for_giver() {
        val registry = MissionRegistry()
        registry.register(Mission(
            id = "m1",
            title = "At sysA",
            giverSystemId = "sysA",
            giverPlanetId = "planetA",
            giverFacilityId = "facA",
            objectives = listOf(
                org.oncraft.mission.model.MissionObjective.VisitSystem("o1", "Visit", "s1")
            )
        ))
        val engine = MissionEngine(registry)
        val available = engine.availableAt("sysA", "planetA", "facA", PlayerProgress.EMPTY)
        assertEquals(1, available.size)
        assertEquals("m1", available[0].id)
    }

    @Test
    fun availableAt_filters_by_prerequisites() {
        val registry = MissionRegistry()
        registry.register(Mission(
            id = "m1",
            title = "Needs ore",
            giverSystemId = "sysA",
            giverPlanetId = "planetA",
            giverFacilityId = "facA",
            prerequisites = listOf(
                org.oncraft.mission.model.MissionPrerequisite.HasItem("iron_ore", 100)
            ),
            objectives = listOf(
                org.oncraft.mission.model.MissionObjective.VisitSystem("o1", "Visit", "s1")
            )
        ))
        val engine = MissionEngine(registry)
        val available = engine.availableAt("sysA", "planetA", "facA", PlayerProgress.EMPTY)
        assertEquals(0, available.size)
    }

    @Test
    fun availableAt_does_not_return_already_active() {
        val registry = MissionRegistry()
        registry.register(Mission(
            id = "m1",
            title = "At sysA",
            giverSystemId = "sysA",
            giverPlanetId = "planetA",
            giverFacilityId = "facA",
            objectives = listOf(
                org.oncraft.mission.model.MissionObjective.VisitSystem("o1", "Visit", "s1")
            )
        ))
        val engine = MissionEngine(registry)
        engine.accept("m1", PlayerProgress.EMPTY)
        val available = engine.availableAt("sysA", "planetA", "facA", PlayerProgress.EMPTY)
        assertEquals(0, available.size)
    }

    @Test
    fun availableAt_unknown_giver_returns_empty() {
        val registry = MissionRegistry()
        registry.register(Mission(
            id = "m1",
            title = "At sysA",
            giverSystemId = "sysA",
            giverPlanetId = "planetA",
            giverFacilityId = "facA",
            objectives = listOf(
                org.oncraft.mission.model.MissionObjective.VisitSystem("o1", "Visit", "s1")
            )
        ))
        val engine = MissionEngine(registry)
        val available = engine.availableAt("unknown", "unknown", "unknown", PlayerProgress.EMPTY)
        assertTrue(available.isEmpty())
    }

    @Test
    fun availableAt_does_not_return_completed_missions() {
        val registry = MissionRegistry()
        registry.register(Mission(
            id = "m1",
            title = "Already done",
            giverSystemId = "sysA",
            giverPlanetId = "planetA",
            giverFacilityId = "facA",
            objectives = listOf(
                org.oncraft.mission.model.MissionObjective.VisitSystem("o1", "Visit", "s1")
            )
        ))
        val engine = MissionEngine(registry)
        engine.accept("m1", PlayerProgress.EMPTY)
        engine.complete("m1")
        val available = engine.availableAt("sysA", "planetA", "facA", PlayerProgress.EMPTY)
        assertEquals(0, available.size)
    }
}
