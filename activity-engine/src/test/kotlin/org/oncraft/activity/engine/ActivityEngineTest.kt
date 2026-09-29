package org.oncraft.activity.engine

import org.junit.jupiter.api.Test
import org.oncraft.activity.model.*
import org.oncraft.event.model.*
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ActivityEngineTest {

    private fun makeRegistry(vararg activities: Activity): ActivityRegistry {
        val reg = ActivityRegistry()
        activities.forEach { reg.register(it) }
        return reg
    }

    @Test
    fun `start activity adds to active`() {
        val activity = Activity(
            id = "bounty_1",
            kind = ActivityKind.WORK,
            title = "Bounty",
            steps = listOf(
                Step(id = "s1", condition = Condition(type = ConditionType.KILL, count = 3)),
            ),
            source = ActivitySource.STATION,
        )
        val engine = ActivityEngine(makeRegistry(activity))

        val state = engine.start("bounty_1", ActivityState.EMPTY, currentTick = 0L)

        assertTrue(state.isActive("bounty_1"))
        assertEquals("s1", state.findActive("bounty_1")?.currentStepId)
        assertEquals(0, state.findActive("bounty_1")?.progress)
    }

    @Test
    fun `start unknown activity is noop`() {
        val engine = ActivityEngine(makeRegistry())
        val state = engine.start("nonexistent", ActivityState.EMPTY, 0L)
        assertTrue(state.isEmpty)
    }

    @Test
    fun `kill progress increments, completes on count`() {
        val activity = Activity(
            id = "bounty_1",
            kind = ActivityKind.WORK,
            title = "Bounty",
            steps = listOf(
                Step(id = "s1", condition = Condition(type = ConditionType.KILL, count = 3)),
            ),
            source = ActivitySource.STATION,
        )
        val engine = ActivityEngine(makeRegistry(activity))
        var state = engine.start("bounty_1", ActivityState.EMPTY, 0L)

        // Убийство 1
        val killEvent = ShipKilledEvent(
            eventId = "e1", timestampMs = 0L,
            shooterId = "player", targetId = "pirate1",
            targetFaction = "pirates", systemId = "sol",
        )
        var result = engine.progress(killEvent, state, 1L)
        state = result.newState
        assertEquals(1, state.findActive("bounty_1")?.progress)
        assertTrue(state.isActive("bounty_1"))

        // Убийство 2
        result = engine.progress(killEvent.copy(eventId = "e2", targetId = "pirate2"), state, 2L)
        state = result.newState
        assertEquals(2, state.findActive("bounty_1")?.progress)

        // Убийство 3 — завершение
        result = engine.progress(killEvent.copy(eventId = "e3", targetId = "pirate3"), state, 3L)
        state = result.newState
        assertFalse(state.isActive("bounty_1"))
        assertTrue(state.isCompleted("bounty_1"))
    }

    @Test
    fun `talk_to matches dialogue completed`() {
        val activity = Activity(
            id = "tutorial",
            kind = ActivityKind.STORY,
            title = "Tutorial",
            steps = listOf(
                Step(id = "talk", condition = Condition(type = ConditionType.TALK_TO, npcId = "barkeeper")),
            ),
            source = ActivitySource.DIALOGUE,
        )
        val engine = ActivityEngine(makeRegistry(activity))
        var state = engine.start("tutorial", ActivityState.EMPTY, 0L)

        val dlg = DialogueCompletedEvent(
            eventId = "e1", timestampMs = 0L,
            playerId = "player", npcId = "barkeeper", dialogueId = "tut_1",
        )
        val result = engine.progress(dlg, state, 1L)
        state = result.newState
        assertTrue(state.isCompleted("tutorial"))
    }

    @Test
    fun `talk_to with different npc is ignored`() {
        val activity = Activity(
            id = "tutorial",
            kind = ActivityKind.STORY,
            title = "Tutorial",
            steps = listOf(
                Step(id = "talk", condition = Condition(type = ConditionType.TALK_TO, npcId = "barkeeper")),
            ),
            source = ActivitySource.DIALOGUE,
        )
        val engine = ActivityEngine(makeRegistry(activity))
        val state = engine.start("tutorial", ActivityState.EMPTY, 0L)

        val dlg = DialogueCompletedEvent(
            eventId = "e1", timestampMs = 0L,
            playerId = "player", npcId = "other", dialogueId = "x",
        )
        val result = engine.progress(dlg, state, 1L)
        assertFalse(result.advanced)
        assertTrue(result.newState.isActive("tutorial"))
    }

    @Test
    fun `two_step activity advances through steps`() {
        val activity = Activity(
            id = "chain",
            kind = ActivityKind.STORY,
            title = "Chain",
            steps = listOf(
                Step(id = "s1",
                    condition = Condition(type = ConditionType.KILL, count = 1),
                    nextStepId = "s2"),
                Step(id = "s2",
                    condition = Condition(type = ConditionType.TALK_TO, npcId = "barkeeper")),
            ),
            source = ActivitySource.STATION,
        )
        val engine = ActivityEngine(makeRegistry(activity))
        var state = engine.start("chain", ActivityState.EMPTY, 0L)

        val kill = ShipKilledEvent(
            eventId = "e1", timestampMs = 0L,
            shooterId = "p", targetId = "x",
            targetFaction = null, systemId = "sol",
        )
        state = engine.progress(kill, state, 1L).newState
        assertEquals("s2", state.findActive("chain")?.currentStepId)
        assertFalse(state.isCompleted("chain"))

        val dlg = DialogueCompletedEvent(
            eventId = "e2", timestampMs = 0L,
            playerId = "p", npcId = "barkeeper", dialogueId = "y",
        )
        state = engine.progress(dlg, state, 2L).newState
        assertTrue(state.isCompleted("chain"))
    }

    @Test
    fun `abandon removes from active`() {
        val activity = Activity(
            id = "bounty_1",
            kind = ActivityKind.WORK,
            title = "Bounty",
            steps = listOf(Step(id = "s1", condition = Condition(type = ConditionType.KILL, count = 3))),
            source = ActivitySource.STATION,
        )
        val engine = ActivityEngine(makeRegistry(activity))
        var state = engine.start("bounty_1", ActivityState.EMPTY, 0L)
        state = engine.abandon("bounty_1", state)
        assertFalse(state.isActive("bounty_1"))
    }
}
