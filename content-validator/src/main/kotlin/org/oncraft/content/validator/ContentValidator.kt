package org.oncraft.content.validator

/**
 * Unified validator for all content cross-layer references.
 *
 * See docs/TD-18-design.md for the full spec.
 */
interface ContentValidator {
    /**
     * Validate all cross-layer references in [snapshot].
     */
    fun validateAll(snapshot: ContentSnapshot): ValidationReport
}
