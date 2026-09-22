package org.oncraft.content.validator

/**
 * Describes how to auto-fix a validation error.
 */
data class FixHint(
    val field: String,
    val action: FixAction,
    val value: Any? = null
)
