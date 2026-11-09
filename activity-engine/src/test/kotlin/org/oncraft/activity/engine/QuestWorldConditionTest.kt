package org.oncraft.activity.engine

import org.junit.jupiter.api.Test
import org.oncraft.activity.model.*
import org.oncraft.event.model.DialogueCompletedEvent
import org.oncraft.event.model.TimeHourPassedEvent
import org.oncraft.event.model.WorldEventOccurredEvent
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QuestWorldConditionTest {
    private fun activity(id: String, condition: Condition) = Activity(
        id = id, kind = ActivityKind.WORK, title = id,
        steps = listOf(Step(id = "objective", condition = condition)), source = ActivitySource.STATION)
    private fun dialogue(npcId: String) = DialogueCompletedEvent(
        eventId = "dialogue-$npcId", timestampMs = 0L, playerId = "player", npcId = npcId, dialogueId = "talk")
    @Test fun `TALK_TO filters generated NPC race archetype and secret`() {
        val quest = activity("profile", Condition(type = ConditionType.TALK_TO, dialogueId = "talk", npcRace = "MORN", npcArchetype = "DEFECTOR", npcHasHiddenMotive = true))
        val facts = mapOf("artist" to NpcQuestFacts("MORN", "DEFECTOR", true), "loyalist" to NpcQuestFacts("MORN", "LOYALIST", false))
        val engine = ActivityEngine(ActivityRegistry().apply { register(quest) }, npcFactsProvider = { facts[it] })
        var state = engine.start("profile", ActivityState.EMPTY, 0L)
        val wrong = engine.progress(dialogue("loyalist"), state, 1L, "player")
        assertFalse(wrong.advanced)
        state = engine.progress(dialogue("artist"), wrong.newState, 2L, "player").newState
        assertTrue(state.isCompleted("profile"))
    }
    @Test fun `SCAN matches world scanner event target and system`() {
        val quest = activity("scan", Condition(type = ConditionType.SCAN, targetId = "derelict", systemId = "sol"))
        val engine = ActivityEngine(ActivityRegistry().apply { register(quest) })
        var state = engine.start("scan", ActivityState.EMPTY, 0L)
        val wrong = WorldEventOccurredEvent("wrong", 0L, "scan_completed", "sol", mapOf("targetId" to "rock"))
        assertFalse(engine.progress(wrong, state, 1L, "player").advanced)
        val right = WorldEventOccurredEvent("right", 0L, "scanner_result", "sol", mapOf("targetId" to "derelict"))
        state = engine.progress(right, state, 2L, "player").newState
        assertTrue(state.isCompleted("scan"))
    }
    @Test fun `SURVIVE uses current step timer and optional location`() {
        val quest = activity("survive", Condition(type = ConditionType.SURVIVE, ticks = 3, locationId = "sol"))
        val engine = ActivityEngine(ActivityRegistry().apply { register(quest) }, locationProvider = { it == "sol" })
        var state = engine.start("survive", ActivityState.EMPTY, 10L)
        val early = TimeHourPassedEvent("early", 0L, 12L, 2L)
        assertFalse(engine.progress(early, state, 12L, "player").advanced)
        val done = TimeHourPassedEvent("done", 0L, 13L, 3L)
        state = engine.progress(done, state, 13L, "player").newState
        assertTrue(state.isCompleted("survive"))
    }
    @Test fun `profile filter fails closed when NPC has no generated profile`() {
        val quest = activity("legacy-npc", Condition(type = ConditionType.TALK_TO, npcRace = "RUNE"))
        val engine = ActivityEngine(ActivityRegistry().apply { register(quest) })
        val state = engine.start("legacy-npc", ActivityState.EMPTY, 0L)
        assertFalse(engine.progress(dialogue("old-save"), state, 1L, "player").advanced)
    }
    @Test fun `DEFEND loss moves to declared failure step without reward`() {
        val quest = Activity(id = "defend", kind = ActivityKind.WORK, title = "Defend", steps = listOf(
            Step(id = "hold", condition = Condition(type = ConditionType.DEFEND, targetId = "convoy", ticks = 5, failureNextStepId = "lost")),
            Step(id = "lost", condition = Condition(type = ConditionType.CHOICE))), source = ActivitySource.STATION)
        val engine = ActivityEngine(ActivityRegistry().apply { register(quest) })
        val state = engine.start("defend", ActivityState.EMPTY, 0L)
        val lost = org.oncraft.event.model.ShipKilledEvent("lost", 0L, "pirate", "convoy", "traders", "sol")
        val result = engine.progress(lost, state, 1L, "player")
        assertTrue(result.advanced)
        assertTrue(result.pendingRewards.isEmpty())
        kotlin.test.assertEquals("lost", result.newState.findActive("defend")?.currentStepId)
    }
    @Test fun `ESCORT abandons on unhandled target loss`() {
        val quest = activity("escort", Condition(type = ConditionType.ESCORT, targetId = "convoy", systemId = "sol"))
        val engine = ActivityEngine(ActivityRegistry().apply { register(quest) })
        var state = engine.start("escort", ActivityState.EMPTY, 0L)
        val lost = org.oncraft.event.model.ShipKilledEvent("lost", 0L, "pirate", "convoy", "traders", "sol")
        state = engine.progress(lost, state, 1L, "player").newState
        assertFalse(state.isActive("escort"))
        assertFalse(state.isCompleted("escort"))
    }
}
