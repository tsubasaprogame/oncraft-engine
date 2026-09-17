package org.oncraft.engine.action

import kotlinx.coroutines.runBlocking
import org.oncraft.formula.FormulaContext
import org.oncraft.formula.Value
import org.oncraft.quest.model.ActiveQuestState
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class CompositeActionTest {

    private val formulaFacade: (String, FormulaContext) -> Value = { expr, _ ->
        when (expr) {
            "100" -> Value.Number(100.0)
            else -> Value.Number(0.0)
        }
    }

    @Test
    fun `CompositeAction executes actions in order`() = runBlocking {
        val setHp = SetParameterAction(
            id = "set_hp",
            parameterId = "hp",
            valueExpr = "100",
            formulaFacade = formulaFacade
        )

        val addAmmo = AddParameterAction(
            id = "add_ammo",
            parameterId = "ammo",
            initialValue = 5.0
        )

        val composite = CompositeAction(
            id = "composite",
            actions = listOf(setHp, addAmmo)
        )

        val state = ActiveQuestState(
            questId = "q1",
            currentLocationId = "loc1",
            parameters = emptyMap()
        )

        val newState = composite.execute(state)
        assertEquals(100.0, newState.parameters["hp"])
        assertEquals(5.0, newState.parameters["ammo"])
    }

    @Test
    fun `CompositeAction with empty list returns same state`() = runBlocking {
        val composite = CompositeAction(
            id = "empty",
            actions = emptyList()
        )

        val state = ActiveQuestState(
            questId = "q1",
            currentLocationId = "loc1",
            parameters = mapOf("x" to 1)
        )

        val newState = composite.execute(state)
        assertEquals(1, newState.parameters["x"])
    }
}
