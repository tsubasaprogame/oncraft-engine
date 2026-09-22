package org.oncraft.content.validator

/**
 * Severity of a validation issue.
 */
enum class Severity {
    /** Hard error. Object cannot be loaded. */
    ERROR,
    /** Soft warning. Object loads, but might behave unexpectedly. */
    WARNING
}
