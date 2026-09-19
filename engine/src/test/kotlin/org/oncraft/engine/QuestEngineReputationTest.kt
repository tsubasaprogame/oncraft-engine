package org.oncraft.engine

import kotlinx.coroutines.runBlocking
import org.oncraft.engine.action.QuestActionRegistry
import org.oncraft.engine.loader.InMemoryQuestLoader
import org.oncraft.formula.FormulaContext
import org.oncraft.formula.Value
import org.oncraft.quest.model.Location
import org.oncraft.quest.model.Parameter
import org.oncraft.quest.model.ParameterType
import org.oncraft.quest.model.Quest
import org.oncraft.quest.model.Transition
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test
import kotlin.test.assertTrue

/**
 * Тесты для sync-методов QuestEngineAPI.
 * Проверяют, что currentQuestSync() доступен без suspend-контекста.
 */
class QuestEngineReputationTest {

    private fun createFormulaFacade(): (String, FormulaContext) -> Value {
        return { _, _ -> Value.Bool(false) }
    }

    @Test
    fun `currentQuestSync returns quest immediately after start`() {
        val quest = Quest(
            id = "test_quest",
            title = "Test Quest",
            factionId = "federation",
            startLocationId = "start",
            parameters = emptyList(),
            locations = mapOf(
                "start" to Location(
                    id = "start",
                    title = "Start",
                    text = "Start",
                    transitions = emptyList()
                )
            ),
            actions = emptyMap()
        )

        val loader = InMemoryQuestLoader(mapOf("test_quest" to quest))
        val registry = QuestActionRegistry()
        val formulaFacade = createFormulaFacade()
        val engine = QuestEngine(loader, registry, formulaFacade)

        runBlocking {
            engine.start(quest)
        }

        // currentQuestSync() — синхронный, не требует suspend
        val syncQuest = engine.currentQuestSync()
        assertNotNull(syncQuest, "currentQuestSync must not return null after start")
        assertEquals("test_quest", syncQuest!!.id)
        assertEquals("federation", syncQuest.factionId)
    }

    @Test
    fun `currentQuestSync returns null before start`() {
        val loader = InMemoryQuestLoader(emptyMap())
        val registry = QuestActionRegistry()
        val formulaFacade = createFormulaFacade()
        val engine = QuestEngine(loader, registry, formulaFacade)

        val syncQuest = engine.currentQuestSync()
        assertTrue(syncQuest == null, "currentQuestSync must return null before start")
    }
}
