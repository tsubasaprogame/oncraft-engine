package org.oncraft.activity.engine

import org.junit.jupiter.api.Test
import org.oncraft.activity.model.*
import org.oncraft.event.model.*
import kotlin.random.Random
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

    // === TD-133: BURNED_OUT достижим в движке ===

    /**
     * Test-anchor: три успешных NO_SLEEP накапливают 75 burnout,
     * четвёртый обязан дать 105 — иначе BURNED_OUT (burnout > 100) мёртв.
     * Если этот тест упадёт — сломано сохранение burnout, и правки
     * симулятора бессмысленны.
     */
    @Test
    fun `4 nosleep give burnout 105`() {
        val activity = Activity(
            id = "corelib",
            kind = ActivityKind.WORK,
            title = "Corelib",
            steps = listOf(
                Step(
                    id = "sleep",
                    condition = Condition(type = ConditionType.CHOICE),
                    choices = listOf(
                        Choice(
                            id = "nosleep",
                            text = "Без сна",
                            // Цикл на самого себя — 4 нажатия подряд.
                            nextStepId = "sleep",
                            onComplete = listOf(Action(type = ActionType.NO_SLEEP, threshold = 25)),
                        ),
                        Choice(id = "end", text = "Спать", nextStepId = null),
                    ),
                ),
            ),
            source = ActivitySource.STATION,
        )
        val engine = ActivityEngine(makeRegistry(activity))
        var state = engine.start("corelib", ActivityState.EMPTY, 0L)
        // Стартовый стаб ≥ порога 25 — все четыре ролла успешны.
        state = state.withActive(
            state.findActive("corelib")!!.copy(questStats = mapOf("stability" to 50))
        )

        repeat(3) {
            val r = engine.chooseStep("corelib", "nosleep", state, 1L, "player1")
            assertTrue(r.advanced, "nosleep-выбор #${it + 1} не применился")
            state = r.newState
        }
        // Три успешных ночи: 25 * 3 = 75
        assertEquals(75, state.findActive("corelib")?.questStats?.get("burnout"))

        // Четвёртая ночь: правило noSleepNights >= 3 → 105
        val fourth = engine.chooseStep("corelib", "nosleep", state, 1L, "player1")
        assertTrue(fourth.advanced, "четвёртый nosleep-выбор не применился")
        state = fourth.newState

        assertEquals(
            105,
            state.findActive("corelib")?.questStats?.get("burnout"),
            "После 4 ночей без сна burnout обязан быть 105 (иначе BURNED_OUT недостижим)",
        )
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
        var result = engine.progress(killEvent, state, 1L, playerId = "player")
        state = result.newState
        assertEquals(1, state.findActive("bounty_1")?.progress)
        assertTrue(state.isActive("bounty_1"))

        // Убийство 2
        result = engine.progress(killEvent.copy(eventId = "e2", targetId = "pirate2"), state, 2L, playerId = "player")
        state = result.newState
        assertEquals(2, state.findActive("bounty_1")?.progress)

        // Убийство 3 — завершение
        result = engine.progress(killEvent.copy(eventId = "e3", targetId = "pirate3"), state, 3L, playerId = "player")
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
        val result = engine.progress(dlg, state, 1L, playerId = "player")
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
        val result = engine.progress(dlg, state, 1L, playerId = "player")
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
        state = engine.progress(kill, state, 1L, playerId = "p").newState
        assertEquals("s2", state.findActive("chain")?.currentStepId)
        assertFalse(state.isCompleted("chain"))

        val dlg = DialogueCompletedEvent(
            eventId = "e2", timestampMs = 0L,
            playerId = "p", npcId = "barkeeper", dialogueId = "y",
        )
        state = engine.progress(dlg, state, 2L, playerId = "p").newState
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

    @Test
    fun `terminal step emits completed event and reward`() {
        val activity = Activity(
            id = "bounty_1",
            kind = ActivityKind.WORK,
            title = "Bounty",
            steps = listOf(
                Step(id = "s1", condition = Condition(type = ConditionType.KILL, count = 1)),
            ),
            reward = Reward(credits = 500),
            source = ActivitySource.STATION,
        )
        val engine = ActivityEngine(makeRegistry(activity))
        var state = engine.start("bounty_1", ActivityState.EMPTY, 0L)

        val kill = ShipKilledEvent(
            eventId = "e1", timestampMs = 0L,
            shooterId = "player", targetId = "x",
            targetFaction = null, systemId = "sol",
        )
        val result = engine.progress(kill, state, 1L, playerId = "player")

        assertEquals(1, result.pendingRewards.size)
        assertEquals(500L, result.pendingRewards[0].credits)
        assertEquals(1, result.publishedEvents.size)
        assertTrue(result.publishedEvents[0] is ActivityCompletedEvent)
    }

    @Test
    fun `step with onComplete emits actions`() {
        val activity = Activity(
            id = "tutorial",
            kind = ActivityKind.STORY,
            title = "Tutorial",
            steps = listOf(
                Step(
                    id = "s1",
                    condition = Condition(type = ConditionType.TALK_TO, npcId = "npc1"),
                    onComplete = listOf(
                        Action(type = ActionType.GIVE_CREDITS, amount = 100),
                    ),
                ),
            ),
            source = ActivitySource.DIALOGUE,
        )
        val engine = ActivityEngine(makeRegistry(activity))
        val state = engine.start("tutorial", ActivityState.EMPTY, 0L)

        val dlg = DialogueCompletedEvent(
            eventId = "e1", timestampMs = 0L,
            playerId = "player", npcId = "npc1", dialogueId = "x",
        )
        val result = engine.progress(dlg, state, 1L, playerId = "player")

        assertEquals(1, result.pendingActions.size)
        assertEquals(ActionType.GIVE_CREDITS, result.pendingActions[0].type)
        assertEquals(100L, result.pendingActions[0].amount)
    }

    @Test
    fun `two_step_activity emits stepCompleted events per step`() {
        val activity = Activity(
            id = "chain",
            kind = ActivityKind.STORY,
            title = "Chain",
            steps = listOf(
                Step(id = "s1",
                    condition = Condition(type = ConditionType.KILL, count = 1),
                    nextStepId = "s2"),
                Step(id = "s2",
                    condition = Condition(type = ConditionType.TALK_TO, npcId = "npc1")),
            ),
            reward = Reward(credits = 1000),
            source = ActivitySource.STATION,
        )
        val engine = ActivityEngine(makeRegistry(activity))
        var state = engine.start("chain", ActivityState.EMPTY, 0L)

        val kill = ShipKilledEvent(
            eventId = "e1", timestampMs = 0L,
            shooterId = "player", targetId = "x",
            targetFaction = null, systemId = "sol",
        )
        var result = engine.progress(kill, state, 1L, playerId = "player")
        state = result.newState
        assertEquals(1, result.publishedEvents.size)
        assertTrue(result.publishedEvents[0] is ActivityStepCompletedEvent)
        assertTrue(result.pendingRewards.isEmpty())

        val dlg = DialogueCompletedEvent(
            eventId = "e2", timestampMs = 0L,
            playerId = "player", npcId = "npc1", dialogueId = "y",
        )
        result = engine.progress(dlg, state, 2L, playerId = "player")
        assertEquals(1, result.publishedEvents.size)
        assertTrue(result.publishedEvents[0] is ActivityCompletedEvent)
        assertEquals(1, result.pendingRewards.size)
    }

    @Test
    fun `choose step advances on valid choice`() {
        val activity = Activity(
            id = "branch",
            kind = ActivityKind.STORY,
            title = "Branch",
            steps = listOf(
                Step(
                    id = "start",
                    condition = Condition(type = ConditionType.TALK_TO, npcId = "npc1"),
                    choices = listOf(
                        Choice(id = "c1", text = "Yes", nextStepId = "yes_step"),
                        Choice(id = "c2", text = "No", nextStepId = null),
                    ),
                ),
                Step(id = "yes_step",
                    condition = Condition(type = ConditionType.WAIT, ticks = 0)),
            ),
            source = ActivitySource.DIALOGUE,
        )
        val engine = ActivityEngine(makeRegistry(activity))
        var state = engine.start("branch", ActivityState.EMPTY, 0L)

        val result = engine.chooseStep("branch", "c1", state, 1L, "player")
        state = result.newState

        assertTrue(result.advanced)
        assertEquals("yes_step", state.findActive("branch")?.currentStepId)
    }

    @Test
    fun `choose step with null next completes activity`() {
        val activity = Activity(
            id = "branch",
            kind = ActivityKind.STORY,
            title = "Branch",
            steps = listOf(
                Step(
                    id = "start",
                    condition = Condition(type = ConditionType.TALK_TO, npcId = "npc1"),
                    choices = listOf(
                        Choice(id = "c1", text = "End", nextStepId = null),
                    ),
                ),
            ),
            reward = Reward(credits = 100),
            source = ActivitySource.DIALOGUE,
        )
        val engine = ActivityEngine(makeRegistry(activity))
        val state = engine.start("branch", ActivityState.EMPTY, 0L)

        val result = engine.chooseStep("branch", "c1", state, 1L, "player")

        assertTrue(result.newState.isCompleted("branch"))
        assertEquals(1, result.pendingRewards.size)
    }

    @Test
    fun `choose step with unknown choice is noop`() {
        val activity = Activity(
            id = "branch",
            kind = ActivityKind.STORY,
            title = "Branch",
            steps = listOf(
                Step(
                    id = "start",
                    condition = Condition(type = ConditionType.TALK_TO, npcId = "npc1"),
                    choices = listOf(Choice(id = "c1", text = "Yes", nextStepId = null)),
                ),
            ),
            source = ActivitySource.DIALOGUE,
        )
        val engine = ActivityEngine(makeRegistry(activity))
        val state = engine.start("branch", ActivityState.EMPTY, 0L)

        val result = engine.chooseStep("branch", "unknown", state, 1L, "player")

        assertFalse(result.advanced)
        assertTrue(result.newState.isActive("branch"))
    }

    @Test
    fun `deliver completes only if item present`() {
        val activity = Activity(
            id = "delivery",
            kind = ActivityKind.WORK,
            title = "Delivery",
            steps = listOf(
                Step(
                    id = "s1",
                    condition = Condition(
                        type = ConditionType.DELIVER,
                        itemId = "package",
                        count = 1,
                        facilityId = "earth_market",
                    ),
                ),
            ),
            source = ActivitySource.STATION,
        )
        val engine = ActivityEngine(makeRegistry(activity))
        var state = engine.start("delivery", ActivityState.EMPTY, 0L)

        val event = FacilityEnteredEvent(
            eventId = "e1", timestampMs = 0L,
            planetId = "earth", facilityId = "earth_market", facilityType = "MARKET",
        )

        // Нет предмета — не продвигается.
        var result = engine.progress(
            event, state, 1L, "player",
            itemChecker = ItemChecker { _, _ -> false },
        )
        assertFalse(result.advanced)
        state = result.newState

        // С предметом — продвигается.
        result = engine.progress(
            event, state, 2L, "player",
            itemChecker = ItemChecker { id, cnt -> id == "package" && cnt <= 1 },
        )
        assertTrue(result.advanced)
        assertTrue(result.newState.isCompleted("delivery"))
    }

    // === TD-22-quest-corelib: ROLL_QUEST_MODE ===

    @Test
    fun `ROLL_QUEST_MODE sets questMode to lies or truth`() {
        val activity = Activity(
            id = "corelib",
            kind = ActivityKind.WORK,
            title = "Corelib",
            steps = listOf(
                Step(
                    id = "d1",
                    condition = Condition(type = ConditionType.CHOICE),
                    onComplete = listOf(Action(type = ActionType.ROLL_QUEST_MODE)),
                    choices = listOf(Choice(id = "c1", text = "Go", nextStepId = "d2")),
                ),
                Step(
                    id = "d2",
                    condition = Condition(type = ConditionType.CHOICE),
                    choices = listOf(Choice(id = "c2", text = "End", nextStepId = null)),
                ),
            ),
            source = ActivitySource.DIALOGUE,
        )
        val engine = ActivityEngine(makeRegistry(activity))
        var state = engine.start("corelib", ActivityState.EMPTY, 0L)

        val result = engine.chooseStep("corelib", "c1", state, 1L, "player1")
        state = result.newState

        val active = state.findActive("corelib")
        assertTrue(active != null)
        assertTrue(active?.questMode == "lies" || active?.questMode == "truth")
    }

    @Test
    fun `ROLL_QUEST_MODE does not re-roll if questMode already set`() {
        val activity = Activity(
            id = "corelib",
            kind = ActivityKind.WORK,
            title = "Corelib",
            steps = listOf(
                Step(
                    id = "d1",
                    condition = Condition(type = ConditionType.CHOICE),
                    onComplete = listOf(Action(type = ActionType.ROLL_QUEST_MODE)),
                    choices = listOf(Choice(id = "c1", text = "Go", nextStepId = "d2")),
                ),
                Step(
                    id = "d2",
                    condition = Condition(type = ConditionType.CHOICE),
                    onComplete = listOf(Action(type = ActionType.ROLL_QUEST_MODE)),
                    choices = listOf(Choice(id = "c2", text = "Go2", nextStepId = "d3")),
                ),
                Step(
                    id = "d3",
                    condition = Condition(type = ConditionType.CHOICE),
                    choices = listOf(Choice(id = "c3", text = "End", nextStepId = null)),
                ),
            ),
            source = ActivitySource.DIALOGUE,
        )
        val engine = ActivityEngine(makeRegistry(activity))
        var state = engine.start("corelib", ActivityState.EMPTY, 0L)

        // Первый ролл на d1
        val result1 = engine.chooseStep("corelib", "c1", state, 1L, "player1")
        state = result1.newState
        val firstMode = state.findActive("corelib")?.questMode
        assertTrue(firstMode != null)

        // Второй ролл на d2 — guard должен сработать, mode тот же
        val result2 = engine.chooseStep("corelib", "c2", state, 2L, "player1")
        state = result2.newState
        assertEquals(firstMode, state.findActive("corelib")?.questMode)
    }
}
