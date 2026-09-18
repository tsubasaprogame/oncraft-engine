package org.oncraft.mission.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.mission.model.Mission

class MissionEngineCompleteTest {

    @Test
    fun complete_with_all_done() {
        val registry = MissionRegistry()
        registry.register(Mission(
            id = "m1",
            title = "Done",
            objectives = listOf(
                org.oncraft.mission.model.MissionObjective.VisitSystem("o1", "Visit", "s1").markDone()
            )
        ))
        val engine = MissionEngine(registry)
        engine.accept("m1", PlayerProgress.EMPTY)
        val result = engine.complete("m1")
        assertTrue(result is org.oncraft.core.errors.Result.Success)
        assertEquals(0, engine.log().activeCount)
        assertEquals(1, engine.log().completedCount)
    }

    @Test
    fun complete_without_all_done() {
        val registry = MissionRegistry()
        registry.register(Mission(
            id = "m1",
            title = "Not done",
            objectives = listOf(
                org.oncraft.mission.model.MissionObjective.VisitSystem("o1", "Visit", "s1")
            )
        ))
        val engine = MissionEngine(registry)
        engine.accept("m1", PlayerProgress.EMPTY)
        val result = engine.complete("m1")
        assertTrue(result is org.oncraft.core.errors.Result.Failure)
        assertEquals(1, engine.log().activeCount)
        assertEquals(0, engine.log().completedCount)
    }

    @Test
    fun complete_unknown_mission() {
        val registry = MissionRegistry()
        val engine = MissionEngine(registry)
        val result = engine.complete("nonexistent")
        assertTrue(result is org.oncraft.core.errors.Result.Failure)
    }
}
