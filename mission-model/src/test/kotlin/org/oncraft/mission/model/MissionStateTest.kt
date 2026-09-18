package org.oncraft.mission.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MissionStateTest {

    private fun makeMission(objectives: List<MissionObjective>): Mission {
        return Mission(id = "m1", title = "Test", objectives = objectives)
    }

    @Test
    fun active_allObjectivesDone_true_when_all_done() {
        val objectives = listOf(
            MissionObjective.VisitSystem("o1", "Visit", "s1").markDone()
        )
        val mission = makeMission(objectives)
        val active = MissionState.Active(mission)
        assertTrue(active.allObjectivesDone)
    }

    @Test
    fun active_allObjectivesDone_false_when_not_all() {
        val objectives = listOf(
            MissionObjective.VisitSystem("o1", "Visit", "s1"),
            MissionObjective.VisitSystem("o2", "Visit2", "s2").markDone()
        )
        val mission = makeMission(objectives)
        val active = MissionState.Active(mission)
        assertFalse(active.allObjectivesDone)
    }

    @Test
    fun active_nextObjective_returns_first_not_done() {
        val objectives = listOf(
            MissionObjective.VisitSystem("o1", "Visit", "s1"),
            MissionObjective.VisitSystem("o2", "Visit2", "s2")
        )
        val mission = makeMission(objectives)
        val active = MissionState.Active(mission)
        assertEquals("o1", active.nextObjective?.id)
    }

    @Test
    fun active_nextObjective_null_when_all_done() {
        val objectives = listOf(
            MissionObjective.VisitSystem("o1", "Visit", "s1").markDone()
        )
        val mission = makeMission(objectives)
        val active = MissionState.Active(mission)
        assertNull(active.nextObjective)
    }

    @Test
    fun active_progressPercent_zero() {
        val objectives = listOf(
            MissionObjective.VisitSystem("o1", "Visit", "s1")
        )
        val active = MissionState.Active(makeMission(objectives))
        assertEquals(0, active.progressPercent)
    }

    @Test
    fun active_progressPercent_fifty() {
        val objectives = listOf(
            MissionObjective.VisitSystem("o1", "Visit", "s1").markDone(),
            MissionObjective.VisitSystem("o2", "Visit2", "s2")
        )
        val active = MissionState.Active(makeMission(objectives))
        assertEquals(50, active.progressPercent)
    }

    @Test
    fun active_progressPercent_hundred() {
        val objectives = listOf(
            MissionObjective.VisitSystem("o1", "Visit", "s1").markDone(),
            MissionObjective.VisitSystem("o2", "Visit2", "s2").markDone()
        )
        val active = MissionState.Active(makeMission(objectives))
        assertEquals(100, active.progressPercent)
    }

    @Test
    fun active_markObjectiveDone_marks_correct() {
        val objectives = listOf(
            MissionObjective.VisitSystem("o1", "Visit", "s1"),
            MissionObjective.VisitSystem("o2", "Visit2", "s2")
        )
        val active = MissionState.Active(makeMission(objectives))
        val updated = active.markObjectiveDone("o1")
        assertTrue(updated.mission.objectives[0].done)
        assertFalse(updated.mission.objectives[1].done)
    }

    @Test
    fun active_markObjectiveDone_ignores_other() {
        val objectives = listOf(
            MissionObjective.VisitSystem("o1", "Visit", "s1"),
            MissionObjective.VisitSystem("o2", "Visit2", "s2")
        )
        val active = MissionState.Active(makeMission(objectives))
        val updated = active.markObjectiveDone("o1")
        // o2 should not be affected
        assertFalse(updated.mission.objectives[1].done)
    }

    @Test
    fun active_markQuestObjectiveDone_marks_complete_quest() {
        val objectives = listOf(
            MissionObjective.CompleteQuest("o1", "Do quest", "qm_test")
        )
        val active = MissionState.Active(makeMission(objectives))
        val updated = active.markQuestObjectiveDone("qm_test")
        assertTrue(updated.mission.objectives[0].done)
    }

    @Test
    fun active_markQuestObjectiveDone_does_not_mark_last_in_chain() {
        val objectives = listOf(
            MissionObjective.CompleteQuestChain("o1", "Chain", listOf("qm_a", "qm_b"))
        )
        val active = MissionState.Active(makeMission(objectives))
        // qm_a is NOT the last, so chain should not be marked done
        val updated = active.markQuestObjectiveDone("qm_a")
        assertFalse(updated.mission.objectives[0].done)
    }

    @Test
    fun active_markQuestObjectiveDone_marks_last_in_chain() {
        val objectives = listOf(
            MissionObjective.CompleteQuestChain("o1", "Chain", listOf("qm_a", "qm_b"))
        )
        val active = MissionState.Active(makeMission(objectives))
        // qm_b IS the last, so chain should be marked done
        val updated = active.markQuestObjectiveDone("qm_b")
        assertTrue(updated.mission.objectives[0].done)
    }
}
