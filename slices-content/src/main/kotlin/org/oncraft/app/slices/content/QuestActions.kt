package org.oncraft.app.slices.content

import org.oncraft.engine.action.QuestActionRegistry
import org.oncraft.engine.action.SetParameterAction
import org.oncraft.formula.Formula
import org.oncraft.formula.FormulaContext
import org.oncraft.formula.Value
import kotlin.random.Random

/**
 * TD-6c: фабрика QuestActionRegistry.
 *
 * Единственное место регистрации actions. Используется и в
 * ContentSlices (для валидации FileQuestSource), и в DomainSlices
 * (для QuestEngine).
 */
object QuestActions {

    fun buildFormulaFacade(seed: Long): (String, FormulaContext) -> Value {
        val random = Random(seed)
        return { expr, ctx -> Formula.evaluate(expr, ctx, random) }
    }

    fun buildRegistry(formulaFacade: (String, FormulaContext) -> Value): QuestActionRegistry {
        val reg = QuestActionRegistry()
        reg.register(SetParameterAction("dec_hp", "hp", "hp - 10", formulaFacade))
        reg.register(SetParameterAction("inc_hp", "hp", "hp + 1", formulaFacade))
        reg.register(SetParameterAction("dec_ammo", "ammo", "ammo - 1", formulaFacade))
        reg.register(SetParameterAction("has_key_check", "has_key", "has_key", formulaFacade))
        reg.register(SetParameterAction("take_key", "has_key", "true", formulaFacade))
        reg.register(SetParameterAction("set_trusts_marcus", "trusts_marcus", "true", formulaFacade))
        reg.register(SetParameterAction("set_knows_truth", "knows_truth", "true", formulaFacade))
        reg.register(SetParameterAction("set_has_container", "has_container", "true", formulaFacade))
        reg.register(SetParameterAction("set_pirate_friendly", "pirate_friendly", "true", formulaFacade))
        reg.register(SetParameterAction("set_marcus_angry", "marcus_angry", "true", formulaFacade))
        reg.register(SetParameterAction("set_colony_saved", "colony_saved", "true", formulaFacade))
        reg.register(SetParameterAction("dec_hp_15", "hp", "hp - 15", formulaFacade))
        reg.register(SetParameterAction("set_trust", "trust_crass", "true", formulaFacade))
        reg.register(SetParameterAction("set_has_capsules", "has_capsules", "true", formulaFacade))
        reg.register(SetParameterAction("set_told_truth", "told_truth", "true", formulaFacade))
        return reg
    }
}
