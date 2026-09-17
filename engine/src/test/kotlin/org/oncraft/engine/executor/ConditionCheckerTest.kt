package org.oncraft.engine.executor

import org.oncraft.engine.formula.StateFormulaContext
import org.oncraft.formula.FormulaContext
import org.oncraft.formula.Value
import org.oncraft.quest.model.ActiveQuestState
import org.oncraft.quest.model.Condition
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ConditionCheckerTest {

    private val checker = ConditionChecker { expr, ctx ->
        when {
            expr == "true" -> Value.Bool(true)
            expr == "false" -> Value.Bool(false)
            expr.startsWith("hp > ") -> {
                val threshold = expr.substringAfter("hp > ").toDouble()
                val hp = (ctx.getParameter("hp")?.toAny() as? Number)?.toDouble() ?: 0.0
                Value.Bool(hp > threshold)
            }
            expr.startsWith("hp <= ") -> {
                val threshold = expr.substringAfter("hp <= ").toDouble()
                val hp = (ctx.getParameter("hp")?.toAny() as? Number)?.toDouble() ?: 0.0
                Value.Bool(hp <= threshold)
            }
            expr.startsWith("ammo >= ") -> {
                val threshold = expr.substringAfter("ammo >= ").toInt()
                val ammo = (ctx.getParameter("ammo")?.toAny() as? Number)?.toInt() ?: 0
                Value.Bool(ammo >= threshold)
            }
            else -> Value.Bool(false)
        }
    }

    @Test
    fun `checkAll with empty conditions returns true`() {
        val ctx = StateFormulaContext(
            ActiveQuestState("q1", "loc1", mapOf("hp" to 100))
        )
        assertTrue(checker.checkAll(emptyList(), ctx))
    }

    @Test
    fun `checkAll with single true condition returns true`() {
        val ctx = StateFormulaContext(
            ActiveQuestState("q1", "loc1", mapOf("hp" to 100))
        )
        val conditions = listOf(Condition("true"))
        assertTrue(checker.checkAll(conditions, ctx))
    }

    @Test
    fun `checkAll with single false condition returns false`() {
        val ctx = StateFormulaContext(
            ActiveQuestState("q1", "loc1", mapOf("hp" to 100))
        )
        val conditions = listOf(Condition("false"))
        assertFalse(checker.checkAll(conditions, ctx))
    }

    @Test
    fun `checkAll with multiple conditions (AND) - all true`() {
        val ctx = StateFormulaContext(
            ActiveQuestState("q1", "loc1", mapOf("hp" to 100, "ammo" to 5))
        )
        val conditions = listOf(
            Condition("hp > 50"),
            Condition("ammo >= 1")
        )
        assertTrue(checker.checkAll(conditions, ctx))
    }

    @Test
    fun `checkAll with multiple conditions (AND) - one false`() {
        val ctx = StateFormulaContext(
            ActiveQuestState("q1", "loc1", mapOf("hp" to 100, "ammo" to 0))
        )
        val conditions = listOf(
            Condition("hp > 50"),
            Condition("ammo >= 1")
        )
        assertFalse(checker.checkAll(conditions, ctx))
    }
}
