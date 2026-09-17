package org.oncraft.quest.model.validation

import org.oncraft.core.constants.QuestConstants
import org.oncraft.quest.model.Location
import org.oncraft.quest.model.Parameter
import org.oncraft.quest.model.Quest
import org.oncraft.quest.model.Transition

/**
 * Validates a [Quest] for structural integrity before execution.
 * Returns a pair: (errors, warnings). Empty errors list means the quest is valid.
 */
class QuestValidator {

    data class ValidationResult(
        val errors: List<String>,
        val warnings: List<String>
    )

    fun validate(quest: Quest, registeredActionIds: Set<String> = emptySet()): ValidationResult {
        val errors = mutableListOf<String>()

        errors += checkStartLocationExists(quest)
        errors += checkLocationIdsMatchKeys(quest)
        errors += checkTransitionTargetsExist(quest)
        errors += checkActionsRegistered(quest, registeredActionIds)
        errors += checkUniqueTransitionIds(quest)
        errors += checkParameterConstraints(quest.parameters)

        val warnings = mutableListOf<String>()
        warnings += checkReachability(quest)
        warnings += checkDeadEnds(quest)

        return ValidationResult(errors, warnings)
    }

    /**
     * Convenience overload returning only errors for backward compatibility.
     * @deprecated Use [validate] which returns both errors and warnings.
     */
    @Deprecated("Use validate(quest, registeredActionIds) returning ValidationResult", ReplaceWith("validate(quest, registeredActionIds).errors"))
    fun validate(quest: Quest, registeredActionIds: Set<String>, ignoreWarnings: Boolean): List<String> {
        return validate(quest, registeredActionIds).errors
    }

    private fun checkStartLocationExists(quest: Quest): List<String> {
        return if (!quest.locations.containsKey(quest.startLocationId)) {
            listOf("Start location '${quest.startLocationId}' not found in locations")
        } else {
            emptyList()
        }
    }

    private fun checkLocationIdsMatchKeys(quest: Quest): List<String> {
        val errors = mutableListOf<String>()
        for ((key, location) in quest.locations) {
            if (key != location.id) {
                errors.add("Location key '$key' does not match location.id '${location.id}'")
            }
        }
        return errors
    }

    private fun checkTransitionTargetsExist(quest: Quest): List<String> {
        val errors = mutableListOf<String>()
        for ((locKey, location) in quest.locations) {
            for (transition in location.transitions) {
                if (!quest.locations.containsKey(transition.targetLocationId)) {
                    errors.add(
                        "Location '$locKey': transition '${transition.id}' " +
                            "targets unknown location '${transition.targetLocationId}'"
                    )
                }
            }
        }
        return errors
    }

    private fun checkActionsRegistered(quest: Quest, registeredActionIds: Set<String>): List<String> {
        if (registeredActionIds.isEmpty()) return emptyList()

        val errors = mutableListOf<String>()
        val allActionIds = buildSet {
            for (location in quest.locations.values) {
                addAll(location.onEnterActions)
                for (transition in location.transitions) {
                    addAll(transition.actions)
                }
            }
        }

        for (actionId in allActionIds) {
            if (!registeredActionIds.contains(actionId)) {
                errors.add("Action '$actionId' is referenced but not registered")
            }
        }
        return errors
    }

    private fun checkUniqueTransitionIds(quest: Quest): List<String> {
        val errors = mutableListOf<String>()
        for ((_, location) in quest.locations) {
            val transitionIds = location.transitions.map { it.id }
            val duplicates = transitionIds.groupingBy { it }
                .eachCount()
                .filterValues { it > 1 }
                .keys
            for (dupId in duplicates) {
                errors.add(
                    "Location '${location.id}': duplicate transition id '$dupId'"
                )
            }
        }
        return errors
    }

    private fun checkParameterConstraints(parameters: List<Parameter>): List<String> {
        val errors = mutableListOf<String>()

        if (parameters.size > QuestConstants.MAX_PARAMETERS) {
            errors.add(
                "Too many parameters: ${parameters.size} > ${QuestConstants.MAX_PARAMETERS}"
            )
        }

        for (param in parameters) {
            if (param.minValue != null && param.maxValue != null &&
                param.minValue > param.maxValue
            ) {
                errors.add(
                    "Parameter '${param.id}': minValue (${param.minValue}) > maxValue (${param.maxValue})"
                )
            }

            if (param.critical && param.minValue == null && param.maxValue == null) {
                errors.add(
                    "Parameter '${param.id}': critical parameter must have minValue or maxValue"
                )
            }
        }

        return errors
    }

    private fun checkReachability(quest: Quest): List<String> {
        val reachable = bfs(quest.startLocationId, quest.locations)
        val unreachable = quest.locations.keys - reachable

        return unreachable.map { locId ->
            "Location '$locId' is unreachable from start '${quest.startLocationId}'"
        }
    }

    private fun bfs(startId: String, locations: Map<String, Location>): Set<String> {
        val visited = mutableSetOf(startId)
        val queue = ArrayDeque<String>().also { it.add(startId) }

        while (queue.isNotEmpty()) {
            val currentId = queue.removeFirst()
            val current = locations[currentId] ?: continue

            for (transition in current.transitions) {
                val targetId = transition.targetLocationId
                if (targetId !in visited && locations.containsKey(targetId)) {
                    visited.add(targetId)
                    queue.add(targetId)
                }
            }
        }

        return visited
    }

    private fun checkDeadEnds(quest: Quest): List<String> {
        val warnings = mutableListOf<String>()
        for ((_, location) in quest.locations) {
            val hasTransitions = location.transitions.isNotEmpty()
            val isTerminal = location.terminal || location.fail

            if (!hasTransitions && !isTerminal) {
                warnings.add(
                    "Location '${location.id}' is a dead end: " +
                        "no transitions and not terminal/fail"
                )
            }
        }
        return warnings
    }
}
