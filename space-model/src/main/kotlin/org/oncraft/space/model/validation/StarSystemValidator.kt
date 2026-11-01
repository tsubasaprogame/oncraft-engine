package org.oncraft.space.model.validation

import org.oncraft.space.model.StarSystem

/**
 * Validation issue severity.
 * Local to :space-model until :content-validator integration.
 */
enum class SystemIssueSeverity { ERROR, WARNING }

data class SystemValidationIssue(
    val severity: SystemIssueSeverity,
    val source: String,
    val message: String
)

data class SystemValidationReport(
    val issues: List<SystemValidationIssue>
) {
    val isValid: Boolean get() = issues.none { it.severity == SystemIssueSeverity.ERROR }
    val errorCount: Int get() = issues.count { it.severity == SystemIssueSeverity.ERROR }
    val warningCount: Int get() = issues.count { it.severity == SystemIssueSeverity.WARNING }
    companion object {
        val EMPTY = SystemValidationReport(emptyList())
    }
}

/**
 * Validates a single StarSystem.
 *
 * v1 scope (internal consistency only):
 * - duplicate planet.id
 * - duplicate moon.id (across all planets)
 * - duplicate facility.id (across planets + moons)
 * - duplicate jumpPoint.id
 * - duplicate station.stationId
 * - duplicate asteroidField.id
 *
 * NOT validated (cross-layer, deferred to TD-18 content-validator):
 * - jumpPoint.targetSystemId exists in galaxy
 * - mission.giverSystemId == this.id
 */
class StarSystemValidator {

    fun validate(system: StarSystem): SystemValidationReport {
        val issues = mutableListOf<SystemValidationIssue>()
        val source = "system:${system.id}"

        // Duplicate planet.id
        val planetIds = system.planets.map { it.id }
        duplicates(planetIds).forEach { dup ->
            issues += SystemValidationIssue(
                SystemIssueSeverity.ERROR, source,
                "Duplicate planet id '$dup'"
            )
        }

        // Duplicate moon.id (across all planets)
        val moonIds = system.planets.flatMap { it.moons }.map { it.id }
        duplicates(moonIds).forEach { dup ->
            issues += SystemValidationIssue(
                SystemIssueSeverity.ERROR, source,
                "Duplicate moon id '$dup'"
            )
        }

        // Duplicate facility.id (across planets + moons)
        val facilityIds = system.planets.flatMap { p ->
            p.facilities.map { it.id } + p.moons.flatMap { m -> m.facilities.map { it.id } }
        }
        duplicates(facilityIds).forEach { dup ->
            issues += SystemValidationIssue(
                SystemIssueSeverity.ERROR, source,
                "Duplicate facility id '$dup'"
            )
        }

        // Duplicate jumpPoint.id
        val jumpIds = system.jumpPoints.map { it.id }
        duplicates(jumpIds).forEach { dup ->
            issues += SystemValidationIssue(
                SystemIssueSeverity.ERROR, source,
                "Duplicate jumpPoint id '$dup'"
            )
        }

        // Duplicate station.stationId
        val stationIds = system.stations.map { it.stationId }
        duplicates(stationIds).forEach { dup ->
            issues += SystemValidationIssue(
                SystemIssueSeverity.ERROR, source,
                "Duplicate station id '$dup'"
            )
        }

        // Duplicate asteroidField.id
        val astIds = system.asteroidFields.map { it.id }
        duplicates(astIds).forEach { dup ->
            issues += SystemValidationIssue(
                SystemIssueSeverity.ERROR, source,
                "Duplicate asteroidField id '$dup'"
            )
        }

        return SystemValidationReport(issues)
    }

    private fun <T> duplicates(items: List<T>): Set<T> =
        items.groupingBy { it }.eachCount().filter { it.value > 1 }.keys
}
