package org.oncraft.mission.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.mission.model.Mission
import org.oncraft.mission.model.MissionLog

class MissionEngineRestoreTest {

    @Test
    fun restore_replaces_log() {
        val registry = MissionRegistry()
        registry.register(Mission(
            id = "m1",
            title = "Restored",
            objectives = listOf(
                org.oncraft.mission.model.MissionObjective.VisitSystem("o1", "Visit", "s1").markDone()
            )
        ))
        val engine = MissionEngine(registry)
        val restoredLog = MissionLog.EMPTY.withActive(
            org.oncraft.mission.model.MissionState.Active(
                Mission(
                    id = "m1",
                    title = "Restored",
                    objectives = listOf(
                        org.oncraft.mission.model.MissionObjective.VisitSystem("o1", "Visit", "s1").markDone()
                    )
                )
            )
        )
        engine.restore(restoredLog)
        assertEquals(1, engine.log().activeCount)
        assertTrue(engine.log().active[0].allObjectivesDone)
    }

    @Test
    fun restore_empty_log() {
        val registry = MissionRegistry()
        val engine = MissionEngine(registry)
        engine.accept("m1", PlayerProgress.EMPTY)
        engine.restore(MissionLog.EMPTY)
        assertEquals(0, engine.log().activeCount)
    }
}
