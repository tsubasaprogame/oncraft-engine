package org.oncraft.engine

import kotlinx.coroutines.runBlocking
import org.oncraft.core.errors.Result
import org.oncraft.engine.action.*
import org.oncraft.formula.FormulaContext
import org.oncraft.formula.Value
import org.oncraft.engine.loader.InMemoryQuestLoader
import org.oncraft.quest.model.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class QuestEngineTest {

    private fun createTestQuest(
        hp: Int = 100,
        ammo: Int = 5
    ): Quest {
        return Quest(
            id = "test_quest",
            title = "Test Quest",
            startLocationId = "start",
            parameters = listOf(
                Parameter("hp", ParameterType.NUMBER, hp.toDouble()),
                Parameter("ammo", ParameterType.NUMBER, ammo.toDouble())
            ),
            locations = mapOf(
                "start" to Location(
                    id = "start",
                    title = "Start",
                    text = "You are at the start.",
                    transitions = listOf(
                        Transition(
                            id = "to_middle",
                            targetLocationId = "middle",
                            text = "Go to middle",
                            conditions = listOf(Condition("hp > 0 && ammo >= 1")),
                            actions = listOf("decrease_ammo")
                        ),
                        Transition(
                            id = "to_fail",
                            targetLocationId = "fail",
                            text = "You fail",
                            conditions = listOf(Condition("hp <= 0")),
                            actions = emptyList()
                        )
                    )
                ),
                "middle" to Location(
                    id = "middle",
                    title = "Middle",
                    text = "You are in the middle.",
                    transitions = listOf(
                        Transition(
                            id = "to_end",
                            targetLocationId = "end",
                            text = "Go to end",
                            conditions = emptyList(),
                            actions = emptyList()
                        )
                    )
                ),
                "end" to Location(
                    id = "end",
                    title = "End",
                    text = "The end.",
                    transitions = emptyList(),
                    terminal = true
                ),
                "fail" to Location(
                    id = "fail",
                    title = "Fail",
                    text = "You failed.",
                    transitions = emptyList(),
                    fail = true
                )
            ),
            actions = emptyMap()
        )
    }

    private fun createFormulaFacade(hp: Double = 100.0, ammo: Double = 5.0): (String, FormulaContext) -> Value {
        return { expr, _ ->
            when {
                expr == "true" -> Value.Bool(true)
                expr == "false" -> Value.Bool(false)
                expr == "hp > 0 && ammo >= 1" -> Value.Bool(hp > 0 && ammo >= 1)
                expr == "hp <= 0" -> Value.Bool(hp <= 0)
                expr == "decrease_ammo" -> Value.Number(ammo - 1)
                expr == "set_hp" -> Value.Number(hp)
                else -> Value.Bool(false)
            }
        }
    }

    @Test
    fun `start initializes quest state`() = runBlocking {
        val quest = createTestQuest(hp = 100, ammo = 5)
        val loader = InMemoryQuestLoader(mapOf("test_quest" to quest))
        val registry = QuestActionRegistry()
        val formulaFacade = createFormulaFacade(100.0, 5.0)

        val engine = QuestEngine(loader, registry, formulaFacade)
        val result = engine.start(quest)

        assertTrue(result.isSuccess())
        val state = result.getOrNull()
        assertNotNull(state)
        assertEquals("test_quest", state!!.questId)
        assertEquals("start", state.currentLocationId)
        assertEquals(100.0, state.parameters["hp"])
        assertEquals(5.0, state.parameters["ammo"])
    }

    @Test
    fun `current() without start returns Failure`() = runBlocking {
        val loader = InMemoryQuestLoader(emptyMap())
        val registry = QuestActionRegistry()
        val formulaFacade = createFormulaFacade()
        val engine = QuestEngine(loader, registry, formulaFacade)

        val result = engine.current()
        assertTrue(result.isFailure())
    }

    @Test
    fun `availableTransitions returns only valid transitions`() = runBlocking {
        val quest = createTestQuest(hp = 100, ammo = 5)
        val loader = InMemoryQuestLoader(mapOf("test_quest" to quest))
        val registry = QuestActionRegistry()
        val formulaFacade = createFormulaFacade(100.0, 5.0)
        val engine = QuestEngine(loader, registry, formulaFacade)

        engine.start(quest)
        val result = engine.availableTransitions()

        assertTrue(result.isSuccess())
        val transitions = result.getOrNull()
        assertNotNull(transitions)
        assertEquals(1, transitions!!.size)
        assertEquals("to_middle", transitions[0].id)
    }

    @Test
    fun `choose transition changes location and executes actions`() = runBlocking {
        val quest = createTestQuest(hp = 100, ammo = 5)
        val loader = InMemoryQuestLoader(mapOf("test_quest" to quest))
        val registry = QuestActionRegistry()
        val formulaFacade = createFormulaFacade(100.0, 5.0)

        registry.register(SetParameterAction(
            id = "decrease_ammo",
            parameterId = "ammo",
            valueExpr = "decrease_ammo",
            formulaFacade = formulaFacade
        ))

        val engine = QuestEngine(loader, registry, formulaFacade)
        engine.start(quest)

        val result = engine.choose("to_middle")
        assertTrue(result.isSuccess())

        val state = result.getOrNull()
        assertEquals("middle", state!!.currentLocationId)
        assertEquals(4.0, state.parameters["ammo"])
    }

    @Test
    fun `choose non-existent transition returns Failure`() = runBlocking {
        val quest = createTestQuest(hp = 100, ammo = 5)
        val loader = InMemoryQuestLoader(mapOf("test_quest" to quest))
        val registry = QuestActionRegistry()
        val formulaFacade = createFormulaFacade(100.0, 5.0)
        val engine = QuestEngine(loader, registry, formulaFacade)

        engine.start(quest)
        val result = engine.choose("nonexistent")

        assertTrue(result.isFailure())
    }

    @Test
    fun `choose when completed returns Failure`() = runBlocking {
        val quest = Quest(
            id = "q1",
            title = "Short Quest",
            startLocationId = "start",
            parameters = emptyList(),
            locations = mapOf(
                "start" to Location(
                    id = "start",
                    title = "Start",
                    text = "Start",
                    transitions = listOf(
                        Transition(
                            id = "t1",
                            targetLocationId = "end",
                            text = "End",
                            conditions = emptyList(),
                            actions = emptyList()
                        )
                    )
                ),
                "end" to Location(
                    id = "end",
                    title = "End",
                    text = "End",
                    transitions = emptyList(),
                    terminal = true
                )
            ),
            actions = emptyMap()
        )

        val loader = InMemoryQuestLoader(mapOf("q1" to quest))
        val registry = QuestActionRegistry()
        val formulaFacade = createFormulaFacade()
        val engine = QuestEngine(loader, registry, formulaFacade)

        engine.start(quest)
        engine.choose("t1")

        val result = engine.choose("t1")
        assertTrue(result.isFailure())
    }

    @Test
    fun `start with hp=0 makes only fail path available`() = runBlocking {
        val quest = createTestQuest(hp = 0, ammo = 5)
        val loader = InMemoryQuestLoader(mapOf("test_quest" to quest))
        val registry = QuestActionRegistry()
        val formulaFacade = createFormulaFacade(0.0, 5.0)
        val engine = QuestEngine(loader, registry, formulaFacade)

        engine.start(quest)
        val result = engine.availableTransitions()

        assertTrue(result.isSuccess())
        val transitions = result.getOrNull()
        assertEquals(1, transitions!!.size)
        assertEquals("to_fail", transitions[0].id)
    }
}
