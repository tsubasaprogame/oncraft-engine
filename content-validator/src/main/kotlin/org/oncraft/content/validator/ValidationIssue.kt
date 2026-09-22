package org.oncraft.content.validator

/**
 * A single validation issue (error or warning).
 *
 * @param severity ERROR or WARNING.
 * @param source Object source, e.g. "mission:find_brother".
 * @param field Field name that caused the issue, e.g. "giverSystemId".
 * @param value Field value, e.g. "sol".
 * @param message Human-readable description.
 * @param fix Auto-fix hint, or null if not fixable.
 */
data class ValidationIssue(
    val severity: Severity,
    val source: String,
    val field: String,
    val value: String,
    val message: String,
    val fix: FixHint? = null
)
