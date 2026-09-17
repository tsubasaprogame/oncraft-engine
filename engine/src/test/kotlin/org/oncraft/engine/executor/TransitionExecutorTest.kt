package org.oncraft.engine.executor

import kotlinx.coroutines.runBlocking
import org.oncraft.engine.action.*
import org.oncraft.engine.formula.StateFormulaContext
import org.oncraft.formula.FormulaContext
import org.oncraft.formula.Value
import org.oncraft.quest.model.ActiveQuestState
import org.oncraft.quest.model.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class TransitionExecutorTest {

    private lateinit var registry: QuestActionRegistry
    private lateinit var checker: ConditionChecker
    private lateinit var executor: TransitionExecutor
    private lateinit var formulaFacade: (String, FormulaContext) -> Value

    @BeforeEach
    fun setup() {
        formulaFacade = { expr, ctx ->
            when (expr) {
                "true" -> Value.Bool(true)
                "false" -> Value.Bool(false)
                "hp > 0" -> {
                    val hp = (ctx.getParameter("hp")?.toAny() as? Number)?.toDouble() ?: 0.0
                    Value.Bool(hp > 0)
                }
                "hp <= 0" -> {
                    val hp = (ctx.getParameter("hp")?.toAny() as? Number)?.toDouble() ?: 0.0
                    Value.Bool(hp <= 0)
                }
                "decrease_ammo" -> Value.Number(4.0)
                "set_hp" -> Value.Number(100.0)
                else -> Value.Bool(false)
            }
        }

        checker = ConditionChecker(formulaFacade)
        registry = QuestActionRegistry()
        executor = TransitionExecutor(registry, checker, formulaFacade)
    }

    private fun createQuest(
        startId: String = "start",
        midId: String = "middle",
        endId: String = "end",
        hpCondition: String = "hp > 0",
        decreaseAmmo: Boolean = true
    ): Pair<Quest, Map<String, QuestAction>> {
        val actions = mutableMapOf<String, QuestAction>()

        val decreaseAction = if (decreaseAmmo) {
            SetParameterAction(
                id = "decrease_ammo",
                parameterId = "ammo",
                valueExpr = "decrease_ammo",
                formulaFacade = formulaFacade
            ).also { actions["decrease_ammo"] = it }
        } else {
            AddParameterAction(id = "noop", parameterId = "noop", initialValue = 0)
                .also { actions["noop"] = it }
        }

        val setHpAction = SetParameterAction(
            id = "set_hp",
            parameterId = "hp",
            valueExpr = "set_hp",
            formulaFacade = formulaFacade
        ).also { actions["set_hp"] = it }

        val quest = Quest(
            id = "test_quest",
            title = "Test Quest",
            startLocationId = startId,
            parameters = listOf(
                Parameter("hp", ParameterType.NUMBER, 100.0),
                Parameter("ammo", ParameterType.NUMBER, 5.0)
            ),
            locations = mapOf(
                startId to Location(
                    id = startId,
                    title = "Start",
                    text = "You are at the start.",
                    transitions = listOf(
                        Transition(
                            id = "to_middle",
                            targetLocationId = midId,
                            text = "Go to middle",
                            conditions = listOf(Condition(hpCondition)),
                            actions = if (decreaseAmmo) listOf("decrease_ammo") else listOf("noop")
                        ),
                        Transition(
                            id = "to_end_fail",
                            targetLocationId = endId,
                            text = "Fail path",
                            conditions = listOf(Condition("hp <= 0")),
                            actions = emptyList(),
                            hidden = false
                        )
                    ),
                    onEnterActions = listOf("set_hp")
                ),
                midId to Location(
                    id = midId,
                    title = "Middle",
                    text = "You are in the middle.",
                    transitions = listOf(
                        Transition(
                            id = "to_end",
                            targetLocationId = endId,
                            text = "Go to end",
                            conditions = emptyList(),
                            actions = emptyList()
                        )
                    )
                ),
                endId to Location(
                    id = endId,
                    title = "End",
                    text = "The end.",
                    transitions = emptyList(),
                    terminal = true
                )
            ),
            actions = mapOf()
        )

        return quest to actions
    }

    @Test
    fun `execute transition without conditions and actions changes location`() = runBlocking {
        val (quest, actions) = createQuest(
            hpCondition = "true", decreaseAmmo = false
        )
        actions.values.forEach { registry.register(it) }

        val state = ActiveQuestState(
            questId = "test_quest",
            currentLocationId = "start",
            parameters = mapOf("hp" to 100.0, "ammo" to 5.0)
        )

        val newState = executor.execute(
            state, quest,
            quest.locations["start"]!!.transitions[0],
            quest.locations["middle"]!!
        )

        assertEquals("middle", newState.currentLocationId)
        assertTrue(newState.visitedLocationIds.contains("middle"))
    }

    @Test
    fun `execute transition with condition passes`() = runBlocking {
        val (quest, actions) = createQuest(hpCondition = "hp > 0")
        actions.values.forEach { registry.register(it) }

        val state = ActiveQuestState(
            questId = "test_quest",
            currentLocationId = "start",
            parameters = mapOf("hp" to 100.0, "ammo" to 5.0)
        )

        val newState = executor.execute(
            state, quest,
            quest.locations["start"]!!.transitions[0],
            quest.locations["middle"]!!
        )

        assertEquals("middle", newState.currentLocationId)
    }

    @Test
    fun `execute transition with condition fails throws`() = runBlocking {
        val (quest, actions) = createQuest(hpCondition = "hp > 0")
        actions.values.forEach { registry.register(it) }

        val state = ActiveQuestState(
            questId = "test_quest",
            currentLocationId = "start",
            parameters = mapOf("hp" to 0.0, "ammo" to 5.0)
        )

        val exception = assertThrows(EngineException::class.java) {
            runBlocking {
                executor.execute(
                    state, quest,
                    quest.locations["start"]!!.transitions[0],
                    quest.locations["middle"]!!
                )
            }
        }
        assertTrue(exception.message!!.contains("Conditions not met"))
    }

    @Test
    fun `execute transition to terminal location completes quest`() = runBlocking {
        val (quest, actions) = createQuest(hpCondition = "true", decreaseAmmo = false)
        actions.values.forEach { registry.register(it) }

        val state = ActiveQuestState(
            questId = "test_quest",
            currentLocationId = "start",
            parameters = mapOf("hp" to 100.0, "ammo" to 5.0)
        )

        val newState = executor.execute(
            state, quest,
            quest.locations["start"]!!.transitions[0],
            quest.locations["middle"]!!
        )

        assertEquals("middle", newState.currentLocationId)
        assertTrue(newState is ActiveQuestState)
    }

    @Test
    fun `execute transition to fail location fails quest`() = runBlocking {
        val (quest, actions) = createQuest(hpCondition = "hp <= 0", decreaseAmmo = false)
        actions.values.forEach { registry.register(it) }

        val state = ActiveQuestState(
            questId = "test_quest",
            currentLocationId = "start",
            parameters = mapOf("hp" to 0.0, "ammo" to 5.0)
        )

        val failTransition = quest.locations["start"]!!.transitions[1]
        val newState = executor.execute(
            state, quest,
            failTransition,
            quest.locations["end"]!!
        )

        assertTrue(newState is CompletedQuestState)
    }

    @Test
    fun `onEnterActions execute after transition actions`() = runBlocking {
        val (quest, actions) = createQuest(hpCondition = "true", decreaseAmmo = false)
        actions.values.forEach { registry.register(it) }

        val state = ActiveQuestState(
            questId = "test_quest",
            currentLocationId = "start",
            parameters = mapOf("hp" to 100.0, "ammo" to 5.0)
        )

        val newState = executor.execute(
            state, quest,
            quest.locations["start"]!!.transitions[0],
            quest.locations["middle"]!!
        )

        assertEquals(100.0, newState.parameters["hp"])
    }
}
