package org.oncraft.content.validator

/**
 * Result of validating content.
 *
 * @param issues List of validation issues (errors + warnings).
 */
data class ValidationReport(
    val issues: List<ValidationIssue>
) {
    val isValid: Boolean
        get() = issues.none { it.severity == Severity.ERROR }

    val errorCount: Int
        get() = issues.count { it.severity == Severity.ERROR }

    val warningCount: Int
        get() = issues.count { it.severity == Severity.WARNING }

    companion object {
        val EMPTY = ValidationReport(emptyList())
    }
}
