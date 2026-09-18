package org.oncraft.mission.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.event.model.CreditsChangedEvent
import org.oncraft.event.model.FacilityEnteredEvent
import org.oncraft.event.model.ItemAddedEvent
import org.oncraft.event.model.PlanetLandedEvent
import org.oncraft.event.model.QuestCompletedEvent
import org.oncraft.event.model.SystemJumpedEvent
import org.oncraft.mission.model.Mission

class MissionEngineProgressTest {

    @Test
    fun systemJumpedEvent_marks_visit_system() {
        val registry = MissionRegistry()
        registry.register(Mission(
            id = "m1",
            title = "Go to beta",
            objectives = listOf(
                org.oncraft.mission.model.MissionObjective.VisitSystem("o1", "Visit", "beta")
            )
        ))
        val engine = MissionEngine(registry)
        engine.accept("m1", PlayerProgress.EMPTY)
        engine.progress(SystemJumpedEvent("e1", 0L, "alpha", "beta", 10, 90))
        val active = engine.log().active[0]
        assertTrue(active.mission.objectives[0].done)
    }

    @Test
    fun systemJumpedEvent_different_system_does_not_mark() {
        val registry = MissionRegistry()
        registry.register(Mission(
            id = "m1",
            title = "Go to beta",
            objectives = listOf(
                org.oncraft.mission.model.MissionObjective.VisitSystem("o1", "Visit", "beta")
            )
        ))
        val engine = MissionEngine(registry)
        engine.accept("m1", PlayerProgress.EMPTY)
        engine.progress(SystemJumpedEvent("e1", 0L, "alpha", "gamma", 10, 90))
        val active = engine.log().active[0]
        assertTrue(!active.mission.objectives[0].done)
    }

    @Test
    fun planetLandedEvent_marks_visit_planet() {
        val registry = MissionRegistry()
        registry.register(Mission(
            id = "m1",
            title = "Land on planet",
            objectives = listOf(
                org.oncraft.mission.model.MissionObjective.VisitPlanet("o1", "Land", "planet_x")
            )
        ))
        val engine = MissionEngine(registry)
        engine.accept("m1", PlayerProgress.EMPTY)
        engine.progress(PlanetLandedEvent("e1", 0L, "sys", "planet_x", "X"))
        val active = engine.log().active[0]
        assertTrue(active.mission.objectives[0].done)
    }

    @Test
    fun facilityEnteredEvent_marks_visit_facility() {
        val registry = MissionRegistry()
        registry.register(Mission(
            id = "m1",
            title = "Enter facility",
            objectives = listOf(
                org.oncraft.mission.model.MissionObjective.VisitFacility("o1", "Enter", "station_1")
            )
        ))
        val engine = MissionEngine(registry)
        engine.accept("m1", PlayerProgress.EMPTY)
        engine.progress(FacilityEnteredEvent("e1", 0L, "planet", "station_1", "shop"))
        val active = engine.log().active[0]
        assertTrue(active.mission.objectives[0].done)
    }

    @Test
    fun itemAddedEvent_with_sufficient_count_marks_collect() {
        val registry = MissionRegistry()
        registry.register(Mission(
            id = "m1",
            title = "Collect ore",
            objectives = listOf(
                org.oncraft.mission.model.MissionObjective.CollectItem("o1", "Collect", "iron_ore", 5)
            )
        ))
        val engine = MissionEngine(registry)
        engine.accept("m1", PlayerProgress.EMPTY)
        engine.progress(ItemAddedEvent("e1", 0L, "p1", "iron_ore", 3, 5))
        val active = engine.log().active[0]
        assertTrue(active.mission.objectives[0].done)
    }

    @Test
    fun itemAddedEvent_with_insufficient_count_does_not_mark() {
        val registry = MissionRegistry()
        registry.register(Mission(
            id = "m1",
            title = "Collect ore",
            objectives = listOf(
                org.oncraft.mission.model.MissionObjective.CollectItem("o1", "Collect", "iron_ore", 10)
            )
        ))
        val engine = MissionEngine(registry)
        engine.accept("m1", PlayerProgress.EMPTY)
        engine.progress(ItemAddedEvent("e1", 0L, "p1", "iron_ore", 3, 5))
        val active = engine.log().active[0]
        assertTrue(!active.mission.objectives[0].done)
    }

    @Test
    fun questCompletedEvent_marks_complete_quest() {
        val registry = MissionRegistry()
        registry.register(Mission(
            id = "m1",
            title = "Do quest",
            objectives = listOf(
                org.oncraft.mission.model.MissionObjective.CompleteQuest("o1", "Do", "qm_test")
            )
        ))
        val engine = MissionEngine(registry)
        engine.accept("m1", PlayerProgress.EMPTY)
        engine.progress(QuestCompletedEvent("e1", 0L, "qm_test", 1))
        val active = engine.log().active[0]
        assertTrue(active.mission.objectives[0].done)
    }

    @Test
    fun questCompletedEvent_for_non_last_in_chain_does_not_mark() {
        val registry = MissionRegistry()
        registry.register(Mission(
            id = "m1",
            title = "Do chain",
            objectives = listOf(
                org.oncraft.mission.model.MissionObjective.CompleteQuestChain("o1", "Chain", listOf("qm_a", "qm_b"))
            )
        ))
        val engine = MissionEngine(registry)
        engine.accept("m1", PlayerProgress.EMPTY)
        engine.progress(QuestCompletedEvent("e1", 0L, "qm_a", 1))
        val active = engine.log().active[0]
        assertTrue(!active.mission.objectives[0].done)
    }

    @Test
    fun questCompletedEvent_for_last_in_chain_marks_done() {
        val registry = MissionRegistry()
        registry.register(Mission(
            id = "m1",
            title = "Do chain",
            objectives = listOf(
                org.oncraft.mission.model.MissionObjective.CompleteQuestChain("o1", "Chain", listOf("qm_a", "qm_b"))
            )
        ))
        val engine = MissionEngine(registry)
        engine.accept("m1", PlayerProgress.EMPTY)
        engine.progress(QuestCompletedEvent("e1", 0L, "qm_b", 1))
        val active = engine.log().active[0]
        assertTrue(active.mission.objectives[0].done)
    }

    @Test
    fun unrelated_event_does_not_change_log() {
        val registry = MissionRegistry()
        registry.register(Mission(
            id = "m1",
            title = "Go somewhere",
            objectives = listOf(
                org.oncraft.mission.model.MissionObjective.VisitSystem("o1", "Visit", "beta")
            )
        ))
        val engine = MissionEngine(registry)
        engine.accept("m1", PlayerProgress.EMPTY)
        val logBefore = engine.log()
        engine.progress(CreditsChangedEvent("e1", 0L, "p1", 100L, 500L, 100L))
        val logAfter = engine.log()
        assertEquals(logBefore.active[0].mission.objectives[0].done, logAfter.active[0].mission.objectives[0].done)
    }
}
