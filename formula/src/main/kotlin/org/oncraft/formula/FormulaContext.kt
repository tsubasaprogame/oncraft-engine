package org.oncraft.formula

/**
 * Provides parameter values for formula evaluation.
 */
interface FormulaContext {
    fun getParameter(name: String): Value?
    fun hasParameter(name: String): Boolean
    fun setParameter(name: String, value: Value)
}
