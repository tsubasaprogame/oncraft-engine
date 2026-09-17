package org.oncraft.engine.action

import kotlinx.coroutines.runBlocking
import org.oncraft.engine.formula.StateFormulaContext
import org.oncraft.formula.Formula
import org.oncraft.formula.FormulaContext
import org.oncraft.formula.Value
import org.oncraft.quest.model.ActiveQuestState
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class SetParameterActionTest {

    private val formulaFacade: (String, FormulaContext) -> Value = { expr, _ ->
        when {
            expr == "100" -> Value.Number(100.0)
            expr == "hp + 10" -> Value.Number(100.0)
            else -> Value.Number(0.0)
        }
    }

    @Test
    fun `SetParameterAction sets value`() = runBlocking {
        val action = SetParameterAction(
            id = "set_hp",
            parameterId = "hp",
            valueExpr = "100",
            formulaFacade = formulaFacade
        )

        val state = ActiveQuestState(
            questId = "q1",
            currentLocationId = "loc1",
            parameters = mapOf("hp" to 50)
        )

        val newState = action.execute(state)
        assertEquals(100.0, newState.parameters["hp"])
    }

    @Test
    fun `SetParameterAction with expression`() = runBlocking {
        val action = SetParameterAction(
            id = "add_hp",
            parameterId = "hp",
            valueExpr = "hp + 10",
            formulaFacade = formulaFacade
        )

        val state = ActiveQuestState(
            questId = "q1",
            currentLocationId = "loc1",
            parameters = mapOf("hp" to 90)
        )

        val newState = action.execute(state)
        assertEquals(100.0, newState.parameters["hp"])
    }

    // --- Tests with real Formula ---

    @Test
    fun `SetParameterAction decrements ammo with Formula`() = runBlocking {
        val action = SetParameterAction(
            id = "dec_ammo",
            parameterId = "ammo",
            valueExpr = "ammo - 1",
            formulaFacade = Formula::evaluate
        )

        val state = ActiveQuestState(
            questId = "q1",
            currentLocationId = "loc1",
            parameters = mapOf("ammo" to 10.0)
        )

        val newState = action.execute(state)
        assertEquals(9.0, newState.parameters["ammo"])
    }

    @Test
    fun `SetParameterAction decrements hp with Formula`() = runBlocking {
        val action = SetParameterAction(
            id = "dec_hp",
            parameterId = "hp",
            valueExpr = "hp - 10",
            formulaFacade = Formula::evaluate
        )

        val state = ActiveQuestState(
            questId = "q1",
            currentLocationId = "loc1",
            parameters = mapOf("hp" to 100.0)
        )

        val newState = action.execute(state)
        assertEquals(90.0, newState.parameters["hp"])
    }

    @Test
    fun `SetParameterAction increments hp with Formula`() = runBlocking {
        val action = SetParameterAction(
            id = "inc_hp",
            parameterId = "hp",
            valueExpr = "hp + 1",
            formulaFacade = Formula::evaluate
        )

        val state = ActiveQuestState(
            questId = "q1",
            currentLocationId = "loc1",
            parameters = mapOf("hp" to 50.0)
        )

        val newState = action.execute(state)
        assertEquals(51.0, newState.parameters["hp"])
    }

    @Test
    fun `SetParameterAction sets boolean with Formula`() = runBlocking {
        val action = SetParameterAction(
            id = "take_key",
            parameterId = "has_key",
            valueExpr = "true",
            formulaFacade = Formula::evaluate
        )

        val state = ActiveQuestState(
            questId = "q1",
            currentLocationId = "loc1",
            parameters = mapOf("has_key" to false)
        )

        val newState = action.execute(state)
        assertEquals(true, newState.parameters["has_key"])
    }

    @Test
    fun `SetParameterAction references current parameter value`() = runBlocking {
        val action = SetParameterAction(
            id = "dec_ammo",
            parameterId = "ammo",
            valueExpr = "ammo - 1",
            formulaFacade = Formula::evaluate
        )

        val state = ActiveQuestState(
            questId = "q1",
            currentLocationId = "loc1",
            parameters = mapOf("ammo" to 5.0)
        )

        // First decrement
        val newState1 = action.execute(state)
        assertEquals(4.0, newState1.parameters["ammo"])

        // Second decrement
        val newState2 = action.execute(newState1)
        assertEquals(3.0, newState2.parameters["ammo"])
    }
}
