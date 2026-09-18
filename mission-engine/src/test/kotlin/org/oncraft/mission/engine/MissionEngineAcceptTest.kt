package org.oncraft.mission.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.mission.model.Mission

class MissionEngineAcceptTest {

    @Test
    fun accept_without_prerequisites() {
        val registry = MissionRegistry()
        registry.register(Mission(
            id = "m1",
            title = "Simple",
            objectives = listOf(
                org.oncraft.mission.model.MissionObjective.VisitSystem("o1", "Visit", "s1")
            )
        ))
        val engine = MissionEngine(registry)
        val result = engine.accept("m1", PlayerProgress.EMPTY)
        assertTrue(result is org.oncraft.core.errors.Result.Success)
        assertEquals(1, engine.log().activeCount)
    }

    @Test
    fun accept_already_active() {
        val registry = MissionRegistry()
        registry.register(Mission(
            id = "m1",
            title = "Simple",
            objectives = listOf(
                org.oncraft.mission.model.MissionObjective.VisitSystem("o1", "Visit", "s1")
            )
        ))
        val engine = MissionEngine(registry)
        engine.accept("m1", PlayerProgress.EMPTY)
        val result = engine.accept("m1", PlayerProgress.EMPTY)
        assertTrue(result is org.oncraft.core.errors.Result.Failure)
    }

    @Test
    fun accept_already_completed() {
        val registry = MissionRegistry()
        registry.register(Mission(
            id = "m1",
            title = "Simple",
            objectives = listOf(
                org.oncraft.mission.model.MissionObjective.VisitSystem("o1", "Visit", "s1").markDone()
            )
        ))
        val engine = MissionEngine(registry)
        engine.accept("m1", PlayerProgress.EMPTY)
        engine.complete("m1")
        val result = engine.accept("m1", PlayerProgress.EMPTY)
        assertTrue(result is org.oncraft.core.errors.Result.Failure)
    }

    @Test
    fun accept_with_unmet_has_item() {
        val registry = MissionRegistry()
        registry.register(Mission(
            id = "m1",
            title = "Needs ore",
            prerequisites = listOf(
                org.oncraft.mission.model.MissionPrerequisite.HasItem("iron_ore", 10)
            ),
            objectives = listOf(
                org.oncraft.mission.model.MissionObjective.VisitSystem("o1", "Visit", "s1")
            )
        ))
        val engine = MissionEngine(registry)
        val result = engine.accept("m1", PlayerProgress.EMPTY)
        assertTrue(result is org.oncraft.core.errors.Result.Failure)
    }

    @Test
    fun accept_with_met_has_item() {
        val registry = MissionRegistry()
        registry.register(Mission(
            id = "m1",
            title = "Needs ore",
            prerequisites = listOf(
                org.oncraft.mission.model.MissionPrerequisite.HasItem("iron_ore", 10)
            ),
            objectives = listOf(
                org.oncraft.mission.model.MissionObjective.VisitSystem("o1", "Visit", "s1")
            )
        ))
        val progress = PlayerProgress(items = mapOf("iron_ore" to 15))
        val engine = MissionEngine(registry)
        val result = engine.accept("m1", progress)
        assertTrue(result is org.oncraft.core.errors.Result.Success)
    }

    @Test
    fun accept_with_has_reputation() {
        val registry = MissionRegistry()
        registry.register(Mission(
            id = "m1",
            title = "Needs rep",
            prerequisites = listOf(
                org.oncraft.mission.model.MissionPrerequisite.HasReputation("faction1", 5)
            ),
            objectives = listOf(
                org.oncraft.mission.model.MissionObjective.VisitSystem("o1", "Visit", "s1")
            )
        ))
        val progress = PlayerProgress(reputation = mapOf("faction1" to 10))
        val engine = MissionEngine(registry)
        val result = engine.accept("m1", progress)
        assertTrue(result is org.oncraft.core.errors.Result.Success)
    }

    @Test
    fun accept_with_completed_mission() {
        val registry = MissionRegistry()
        registry.register(Mission(
            id = "m1",
            title = "Needs prev mission",
            prerequisites = listOf(
                org.oncraft.mission.model.MissionPrerequisite.CompletedMission("m0")
            ),
            objectives = listOf(
                org.oncraft.mission.model.MissionObjective.VisitSystem("o1", "Visit", "s1")
            )
        ))
        val progress = PlayerProgress(completedMissionIds = setOf("m0"))
        val engine = MissionEngine(registry)
        val result = engine.accept("m1", progress)
        assertTrue(result is org.oncraft.core.errors.Result.Success)
    }
}
