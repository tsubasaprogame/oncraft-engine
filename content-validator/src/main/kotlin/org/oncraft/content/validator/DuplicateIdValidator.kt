package org.oncraft.content.validator

/**
 * Finds duplicate ids in a list of objects.
 *
 * Generic: works for Mission, Blueprint, Dialogue, Faction, etc.
 * Does NOT know about any specific model. Caller provides idExtractor.
 *
 * Logic:
 * - For each duplicated id -> one ERROR issue (not one per object).
 * - Fix hint: FixHint(field="id", action=SKIP, value=<id>).
 *   AppContext (TD-18.3) must skip ALL objects with this id.
 *
 * Rationale: registries use Map<String, X>, silently overriding.
 * We do not guess which one is "correct" -> skip all + log.
 */
class DuplicateIdValidator {

    /**
     * @param objects Objects to check.
     * @param idExtractor Extracts the id from each object.
     * @param typeName Type name for issue source, e.g. "mission".
     */
    fun <T> validate(
        objects: List<T>,
        idExtractor: (T) -> String,
        typeName: String
    ): ValidationReport {
        if (objects.isEmpty()) return ValidationReport.EMPTY

        val idCounts = mutableMapOf<String, Int>()
        for (obj in objects) {
            val id = idExtractor(obj)
            idCounts[id] = (idCounts[id] ?: 0) + 1
        }

        val duplicates = idCounts.filter { it.value > 1 }.keys
        if (duplicates.isEmpty()) return ValidationReport.EMPTY

        val issues = duplicates.map { dupId ->
            ValidationIssue(
                severity = Severity.ERROR,
                source = "$typeName:$dupId",
                field = "id",
                value = dupId,
                message = "Duplicate $typeName id '$dupId' (appears ${idCounts[dupId]} times); all skipped",
                fix = FixHint(
                    field = "id",
                    action = FixAction.SKIP,
                    value = dupId
                )
            )
        }
        return ValidationReport(issues)
    }
}
