package org.oncraft.content.validator

import org.oncraft.blueprint.model.EntityBlueprint

/**
 * Validates EntityBlueprint cross-layer references.
 *
 * v1 scope:
 * - faction: optional reference, WARNING + SET_NULL if missing.
 *
 * NOT validated in v1:
 * - dialogue: dialogues loaded after blueprints in AppContext.
 *   Deferred to TD-18.5c (reorder or two-pass).
 * - behavior: free-text string, not a reference.
 */
class BlueprintValidator {

    fun validate(
        blueprints: List<EntityBlueprint>,
        snapshot: ContentSnapshot
    ): ValidationReport {
        val issues = mutableListOf<ValidationIssue>()
        for (bp in blueprints) {
            val source = "blueprint:${bp.id}"

            val faction = bp.faction
            if (!faction.isNullOrEmpty() && faction !in snapshot.factionIds) {
                issues += ValidationIssue(
                    severity = Severity.WARNING,
                    source = source,
                    field = "faction",
                    value = faction,
                    message = "Faction '$faction' not found, will be set to null",
                    fix = FixHint(
                        field = "faction",
                        action = FixAction.SET_NULL
                    )
                )
            }
        }
        return ValidationReport(issues)
    }
}
