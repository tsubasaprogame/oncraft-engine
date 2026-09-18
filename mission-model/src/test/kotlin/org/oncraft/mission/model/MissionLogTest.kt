package org.oncraft.mission.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MissionLogTest {

    private fun makeActive(id: String): MissionState.Active {
        val mission = Mission(id = id, title = "Test", objectives = listOf(
            MissionObjective.VisitSystem("o1", "Visit", "s1")
        ))
        return MissionState.Active(mission)
    }

    @Test
    fun empty_is_empty() {
        assertTrue(MissionLog.EMPTY.isEmpty)
    }

    @Test
    fun withActive_adds_new() {
        val log = MissionLog.EMPTY.withActive(makeActive("m1"))
        assertEquals(1, log.activeCount)
        assertTrue(log.isActive("m1"))
    }

    @Test
    fun withActive_duplicate_is_noop() {
        val log = MissionLog.EMPTY.withActive(makeActive("m1"))
        val log2 = log.withActive(makeActive("m1"))
        assertEquals(1, log2.activeCount)
    }

    @Test
    fun findActive_by_id() {
        val log = MissionLog.EMPTY.withActive(makeActive("m1"))
        val found = log.findActive("m1")
        assertEquals("m1", found?.mission?.id)
    }

    @Test
    fun findActive_not_found() {
        val log = MissionLog.EMPTY.withActive(makeActive("m1"))
        assertNull(log.findActive("nonexistent"))
    }

    @Test
    fun isActive_returns_true() {
        val log = MissionLog.EMPTY.withActive(makeActive("m1"))
        assertTrue(log.isActive("m1"))
    }

    @Test
    fun isActive_returns_false() {
        val log = MissionLog.EMPTY.withActive(makeActive("m1"))
        assertFalse(log.isActive("nonexistent"))
    }

    @Test
    fun isCompleted_returns_true() {
        val log = MissionLog.EMPTY.withActive(makeActive("m1"))
        val log2 = log.complete("m1")
        assertTrue(log2.isCompleted("m1"))
    }

    @Test
    fun updateActive_replaces() {
        val active = makeActive("m1")
        val log = MissionLog.EMPTY.withActive(active)
        val updatedActive = MissionState.Active(
            active.mission.copy(title = "Updated Title")
        )
        val log2 = log.updateActive(updatedActive)
        assertEquals("Updated Title", log2.active[0].mission.title)
    }

    @Test
    fun complete_moves_to_completed() {
        val log = MissionLog.EMPTY.withActive(makeActive("m1"))
        val log2 = log.complete("m1", tick = 42L)
        assertEquals(0, log2.activeCount)
        assertEquals(1, log2.completedCount)
        assertEquals(42L, log2.completed[0].completedAtTick)
    }

    @Test
    fun complete_unknown_is_noop() {
        val log = MissionLog.EMPTY.withActive(makeActive("m1"))
        val log2 = log.complete("nonexistent")
        assertEquals(1, log2.activeCount)
        assertEquals(0, log2.completedCount)
    }

    @Test
    fun fail_moves_to_failed() {
        val log = MissionLog.EMPTY.withActive(makeActive("m1"))
        val log2 = log.fail("m1", "Player died")
        assertEquals(0, log2.activeCount)
        assertEquals(1, log2.failedCount)
        assertEquals("Player died", log2.failed[0].reason)
    }

    @Test
    fun complete_repeatable_does_not_add_to_completed() {
        val mission = Mission(
            id = "m1",
            title = "Contract",
            repeatable = true,
            objectives = listOf(MissionObjective.VisitSystem("o1", "Visit", "s1"))
        )
        val log = MissionLog.EMPTY.withActive(MissionState.Active(mission))
        val log2 = log.complete("m1")
        assertEquals(0, log2.activeCount)
        assertEquals(0, log2.completedCount)
    }

    @Test
    fun complete_non_repeatable_adds_to_completed() {
        val mission = Mission(
            id = "m1",
            title = "Story",
            repeatable = false,
            objectives = listOf(MissionObjective.VisitSystem("o1", "Visit", "s1"))
        )
        val log = MissionLog.EMPTY.withActive(MissionState.Active(mission))
        val log2 = log.complete("m1")
        assertEquals(0, log2.activeCount)
        assertEquals(1, log2.completedCount)
    }

    @Test
    fun repeatable_mission_can_be_taken_again_after_complete() {
        val mission = Mission(
            id = "m1",
            title = "Contract",
            repeatable = true,
            objectives = listOf(MissionObjective.VisitSystem("o1", "Visit", "s1"))
        )
        var log = MissionLog.EMPTY.withActive(MissionState.Active(mission))
        log = log.complete("m1")
        log = log.withActive(MissionState.Active(mission))
        assertEquals(1, log.activeCount)
    }
}
