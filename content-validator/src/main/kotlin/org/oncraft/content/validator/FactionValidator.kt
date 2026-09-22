package org.oncraft.content.validator

import org.oncraft.faction.model.Faction

/**
 * Validates Faction cross-layer references.
 *
 * v1 scope:
 * - hostileTo: all ids must exist in snapshot.factionIds.
 * - alliedTo: all ids must exist in snapshot.factionIds.
 * - self-reference: faction cannot be hostile/allied to itself.
 * - overlap: id cannot be both hostile and allied to same faction.
 *
 * Fix: WARNING only, no auto-fix.
 * Reason: list-level fix would require a new FixAction (FILTER_LIST).
 * Runtime fallback: FactionRegistry.get(brokenId) returns null -> conflict ignored.
 */
class FactionValidator {

    fun validate(
        factions: List<Faction>,
        snapshot: ContentSnapshot
    ): ValidationReport {
        val issues = mutableListOf<ValidationIssue>()
        for (faction in factions) {
            val source = "faction:${faction.id}"

            // hostileTo
            for (targetId in faction.hostileTo) {
                when {
                    targetId == faction.id -> issues += ValidationIssue(
                        severity = Severity.WARNING,
                        source = source,
                        field = "hostileTo",
                        value = targetId,
                        message = "Faction is hostile to itself; ignored",
                        fix = null
                    )
                    targetId !in snapshot.factionIds -> issues += ValidationIssue(
                        severity = Severity.WARNING,
                        source = source,
                        field = "hostileTo",
                        value = targetId,
                        message = "Faction '$targetId' not found; conflict ignored at runtime",
                        fix = null
                    )
                }
            }

            // alliedTo
            for (targetId in faction.alliedTo) {
                when {
                    targetId == faction.id -> issues += ValidationIssue(
                        severity = Severity.WARNING,
                        source = source,
                        field = "alliedTo",
                        value = targetId,
                        message = "Faction is allied to itself; ignored",
                        fix = null
                    )
                    targetId !in snapshot.factionIds -> issues += ValidationIssue(
                        severity = Severity.WARNING,
                        source = source,
                        field = "alliedTo",
                        value = targetId,
                        message = "Faction '$targetId' not found; alliance ignored at runtime",
                        fix = null
                    )
                }
            }

            // overlap: same targetId in both hostileTo and alliedTo
            val hostileSet = faction.hostileTo.toSet()
            val alliedSet = faction.alliedTo.toSet()
            val overlap = hostileSet.intersect(alliedSet)
            for (targetId in overlap) {
                issues += ValidationIssue(
                    severity = Severity.WARNING,
                    source = source,
                    field = "hostileTo+alliedTo",
                    value = targetId,
                    message = "Faction '$targetId' is both hostile and allied; conflict ignored",
                    fix = null
                )
            }
        }
        return ValidationReport(issues)
    }
}
