package org.oncraft.content.validator

/**
 * Hint for auto-fix at L1 Startup.
 * If null in ValidationIssue -> object must be skipped.
 */
enum class FixAction {
    /** Replace field value with [FixHint.value]. */
    REPLACE,
    /** Set field to null (for optional references). */
    SET_NULL,
    /** Skip this object entirely (safe fallback). */
    SKIP
}
