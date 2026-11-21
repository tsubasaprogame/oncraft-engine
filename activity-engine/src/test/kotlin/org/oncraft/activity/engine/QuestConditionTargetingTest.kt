package org.oncraft.activity.engine

import org.junit.jupiter.api.Test
import org.oncraft.activity.model.*
import org.oncraft.event.model.ShipKilledEvent
import org.oncraft.event.model.TimeHourPassedEvent
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QuestConditionTargetingTest {
    private fun engine(vararg activities: Activity): ActivityEngine {
        val registry = ActivityRegistry()
        activities.forEach(registry::register)
        return ActivityEngine(registry)
    }
    private fun kill(targetId: String, shooterId: String = "player") = ShipKilledEvent(
        eventId = "kill-$targetId-$shooterId", timestampMs = 0L, shooterId = shooterId,
        targetId = targetId, targetFaction = "pirates", systemId = "sol",
    )
    private fun hour(tick: Long) = TimeHourPassedEvent(
        eventId = "hour-$tick", timestampMs = tick, currentTick = tick, totalHoursElapsed = tick,
    )
    @Test fun `WAIT waits for declared ticks from current step entry`() {
        val activity = Activity(id = "wait", kind = ActivityKind.WORK, title = "Wait",
            steps = listOf(Step(id = "hold", condition = Condition(type = ConditionType.WAIT, ticks = 3))),
            source = ActivitySource.STATION)
        val engine = engine(activity)
        var state = engine.start("wait", ActivityState.EMPTY, currentTick = 10L)
        val early = engine.progress(hour(12L), state, 12L, "player")
        assertFalse(early.advanced)
        assertEquals(10L, early.newState.findActive("wait")?.currentStepStartedAtTick)
        state = engine.progress(hour(13L), early.newState, 13L, "player").newState
        assertTrue(state.isCompleted("wait"))
    }
    @Test fun `WAIT timer resets when entering next step`() {
        val activity = Activity(id = "wait-chain", kind = ActivityKind.WORK, title = "Wait chain",
            steps = listOf(
                Step(id = "first", condition = Condition(type = ConditionType.WAIT, ticks = 1), nextStepId = "second"),
                Step(id = "second", condition = Condition(type = ConditionType.WAIT, ticks = 2))),
            source = ActivitySource.STATION)
        val engine = engine(activity)
        var state = engine.start("wait-chain", ActivityState.EMPTY, 0L)
        state = engine.progress(hour(1L), state, 1L, "player").newState
        assertEquals(1L, state.findActive("wait-chain")?.currentStepStartedAtTick)
        val early = engine.progress(hour(2L), state, 2L, "player")
        assertFalse(early.advanced)
        state = engine.progress(hour(3L), early.newState, 3L, "player").newState
        assertTrue(state.isCompleted("wait-chain"))
    }
    @Test fun `KILL accepts only requested target`() {
        val activity = Activity(id = "target", kind = ActivityKind.WORK, title = "Target",
            steps = listOf(Step(id = "kill", condition = Condition(type = ConditionType.KILL,
                targetId = "flagship", factionId = "pirates"))), source = ActivitySource.STATION)
        val engine = engine(activity)
        var state = engine.start("target", ActivityState.EMPTY, 0L)
        val wrong = engine.progress(kill("scout"), state, 1L, "player")
        assertFalse(wrong.advanced)
        state = engine.progress(kill("flagship"), wrong.newState, 2L, "player").newState
        assertTrue(state.isCompleted("target"))
    }
    @Test fun `KILL can require player as shooter without changing legacy default`() {
        val playerOnly = Activity(id = "player-only", kind = ActivityKind.WORK, title = "Player only",
            steps = listOf(Step(id = "kill", condition = Condition(type = ConditionType.KILL, requirePlayerKill = true))),
            source = ActivitySource.STATION)
        val legacy = playerOnly.copy(id = "legacy", steps = listOf(Step(id = "kill", condition = Condition(type = ConditionType.KILL))))
        val engine = engine(playerOnly, legacy)
        var state = engine.start("player-only", ActivityState.EMPTY, 0L)
        state = engine.start("legacy", state, 0L)
        val allyKill = engine.progress(kill("pirate", "ally"), state, 1L, "player")
        assertTrue(allyKill.newState.isActive("player-only"))
        assertTrue(allyKill.newState.isCompleted("legacy"))
        state = engine.progress(kill("pirate-2"), allyKill.newState, 2L, "player").newState
        assertTrue(state.isCompleted("player-only"))
    }
    @Test fun `old active save without step timestamp uses quest start as fallback`() {
        val activity = Activity(id = "old-save", kind = ActivityKind.WORK, title = "Old save",
            steps = listOf(Step(id = "wait", condition = Condition(type = ConditionType.WAIT, ticks = 5))),
            source = ActivitySource.STATION)
        val engine = engine(activity)
        val oldState = ActivityState.EMPTY.withActive(ActiveActivity(activityId = "old-save", currentStepId = "wait", startedAtTick = 10L))
        val early = engine.progress(hour(14L), oldState, 14L, "player")
        assertFalse(early.advanced)
        val done = engine.progress(hour(15L), early.newState, 15L, "player")
        assertTrue(done.newState.isCompleted("old-save"))
    }
}
