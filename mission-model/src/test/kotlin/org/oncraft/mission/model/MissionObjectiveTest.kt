package org.oncraft.mission.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class MissionObjectiveTest {

    @Test
    fun visit_system_mark_done() {
        val obj = MissionObjective.VisitSystem("o1", "Visit system", "sys1")
        assertFalse(obj.done)
        val done = obj.markDone()
        assertTrue(done.done)
        assertFalse(obj.done)
    }

    @Test
    fun visit_planet_mark_done() {
        val obj = MissionObjective.VisitPlanet("o1", "Land", "planet1")
        assertFalse(obj.done)
        val done = obj.markDone()
        assertTrue(done.done)
        assertFalse(obj.done)
    }

    @Test
    fun visit_facility_mark_done() {
        val obj = MissionObjective.VisitFacility("o1", "Enter facility", "fac1")
        assertFalse(obj.done)
        val done = obj.markDone()
        assertTrue(done.done)
        assertFalse(obj.done)
    }

    @Test
    fun collect_item_mark_done() {
        val obj = MissionObjective.CollectItem("o1", "Collect ore", "iron_ore", 5)
        assertFalse(obj.done)
        val done = obj.markDone()
        assertTrue(done.done)
        assertFalse(obj.done)
    }

    @Test
    fun complete_quest_mark_done() {
        val obj = MissionObjective.CompleteQuest("o1", "Do quest", "qm_quest1")
        assertFalse(obj.done)
        val done = obj.markDone()
        assertTrue(done.done)
        assertFalse(obj.done)
    }

    @Test
    fun complete_quest_chain_mark_done() {
        val obj = MissionObjective.CompleteQuestChain("o1", "Do chain", listOf("qm1", "qm2"))
        assertFalse(obj.done)
        val done = obj.markDone()
        assertTrue(done.done)
        assertFalse(obj.done)
    }

    @Test
    fun complete_quest_chain_empty_questIds_throws() {
        assertThrows<IllegalArgumentException> {
            MissionObjective.CompleteQuestChain("o1", "Chain", emptyList())
        }
    }

    @Test
    fun mark_done_returns_new_object() {
        val original = MissionObjective.VisitSystem("o1", "Visit", "sys1")
        val modified = original.markDone()
        assertFalse(original.done)
        assertTrue(modified.done)
        assertEquals(original.id, modified.id)
        assertEquals(original.description, modified.description)
        assertEquals(original.systemId, (modified as MissionObjective.VisitSystem).systemId)
    }
}
