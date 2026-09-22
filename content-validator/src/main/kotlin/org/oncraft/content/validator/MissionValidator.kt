package org.oncraft.content.validator

import org.oncraft.mission.model.Mission

/**
 * Validates Mission cross-layer references.
 *
 * v1 scope:
 * - giverSystemId: required-if-present, ERROR + SKIP if missing.
 * - giverPlanetId: optional, WARNING + SET_NULL if missing.
 * - giverFacilityId: optional, WARNING + SET_NULL if missing.
 * - All three empty: WARNING (mission will never appear via availableAt).
 *
 * Does NOT apply fixes. Only reports. Applying is done in AppContext (TD-18.3).
 */
class MissionValidator {

    fun validate(missions: List<Mission>, snapshot: ContentSnapshot): ValidationReport {
        val issues = mutableListOf<ValidationIssue>()
        for (mission in missions) {
            val source = "mission:${mission.id}"
            var hasAnyGiver = false

            // giverSystemId
            if (mission.giverSystemId.isNotEmpty()) {
                hasAnyGiver = true
                if (mission.giverSystemId !in snapshot.systemIds) {
                    issues += ValidationIssue(
                        severity = Severity.ERROR,
                        source = source,
                        field = "giverSystemId",
                        value = mission.giverSystemId,
                        message = "System '${mission.giverSystemId}' not found in content",
                        fix = FixHint(
                            field = "giverSystemId",
                            action = FixAction.SKIP
                        )
                    )
                }
            }

            // giverPlanetId (optional)
            if (mission.giverPlanetId.isNotEmpty()) {
                hasAnyGiver = true
                if (mission.giverPlanetId !in snapshot.planetIds) {
                    issues += ValidationIssue(
                        severity = Severity.WARNING,
                        source = source,
                        field = "giverPlanetId",
                        value = mission.giverPlanetId,
                        message = "Planet '${mission.giverPlanetId}' not found, will be set to null",
                        fix = FixHint(
                            field = "giverPlanetId",
                            action = FixAction.SET_NULL
                        )
                    )
                }
            }

            // giverFacilityId (optional)
            if (mission.giverFacilityId.isNotEmpty()) {
                hasAnyGiver = true
                if (mission.giverFacilityId !in snapshot.facilityIds) {
                    issues += ValidationIssue(
                        severity = Severity.WARNING,
                        source = source,
                        field = "giverFacilityId",
                        value = mission.giverFacilityId,
                        message = "Facility '${mission.giverFacilityId}' not found, will be set to null",
                        fix = FixHint(
                            field = "giverFacilityId",
                            action = FixAction.SET_NULL
                        )
                    )
                }
            }

            // No giver at all -> mission will never appear
            if (!hasAnyGiver) {
                issues += ValidationIssue(
                    severity = Severity.WARNING,
                    source = source,
                    field = "giverSystemId",
                    value = "",
                    message = "Mission has no giver location; will never be available via availableAt",
                    fix = null
                )
            }
        }
        return ValidationReport(issues)
    }
}
