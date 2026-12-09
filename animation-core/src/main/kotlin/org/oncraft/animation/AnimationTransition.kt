package org.oncraft.animation

/** Comparison operator for a numeric [AnimationCondition]. */
enum class NumericComparison {
    EQUALS,
    NOT_EQUALS,
    GREATER,
    GREATER_OR_EQUAL,
    LESS,
    LESS_OR_EQUAL,
}

/**
 * One condition of an [AnimationTransition]. Every condition is ANDed with the others by the state
 * machine.
 *
 * A condition that refers to a missing parameter, or to a parameter of another type, is `false`;
 * the state machine never throws for data-dependent mismatches at runtime. Structurally invalid
 * conditions (blank names, non-finite numeric thresholds) are rejected here, at construction.
 */
sealed class AnimationCondition {
    abstract val parameter: String

    abstract fun isSatisfiedBy(parameters: AnimationParameterSet): Boolean

    /** Compares a float parameter with [value] using [comparison]. */
    data class Numeric(
        override val parameter: String,
        val comparison: NumericComparison,
        val value: Float,
    ) : AnimationCondition() {
        init {
            requireParameterName(parameter)
            if (!value.isFinite()) {
                throw AnimationException(
                    "Animation condition for '$parameter' must compare against a finite value, got $value",
                )
            }
        }

        override fun isSatisfiedBy(parameters: AnimationParameterSet): Boolean {
            val actual = parameters.floatOrNull(parameter) ?: return false
            return when (comparison) {
                NumericComparison.EQUALS -> actual == value
                NumericComparison.NOT_EQUALS -> actual != value
                NumericComparison.GREATER -> actual > value
                NumericComparison.GREATER_OR_EQUAL -> actual >= value
                NumericComparison.LESS -> actual < value
                NumericComparison.LESS_OR_EQUAL -> actual <= value
            }
        }
    }

    /** Requires a boolean parameter to equal [value]. */
    data class BoolEquals(
        override val parameter: String,
        val value: Boolean,
    ) : AnimationCondition() {
        init {
            requireParameterName(parameter)
        }

        override fun isSatisfiedBy(parameters: AnimationParameterSet): Boolean =
            parameters.boolOrNull(parameter) == value
    }

    /** Requires a string parameter to equal [value]. */
    data class StringEquals(
        override val parameter: String,
        val value: String,
    ) : AnimationCondition() {
        init {
            requireParameterName(parameter)
        }

        override fun isSatisfiedBy(parameters: AnimationParameterSet): Boolean =
            parameters.stringOrNull(parameter) == value
    }
}

/**
 * A directed transition between two [AnimationState] names.
 *
 * [conditions] must all be satisfied. An empty list makes the transition unconditional. [priority]
 * breaks ties deterministically: among valid transitions the highest priority wins, and equal
 * priorities keep the earliest transition in the state machine's constructor list. A
 * [durationSeconds] of `0` switches instantly; a positive value crossfades over that many seconds.
 * Self-transitions are not supported.
 */
class AnimationTransition(
    val from: String,
    val to: String,
    conditions: List<AnimationCondition> = emptyList(),
    val durationSeconds: Float = 0f,
    val priority: Int = 0,
) {
    val conditions: List<AnimationCondition> = conditions.toList()

    init {
        if (from.isBlank()) {
            throw AnimationException("Animation transition source state name must not be blank")
        }
        if (to.isBlank()) {
            throw AnimationException("Animation transition target state name must not be blank")
        }
        if (from == to) {
            throw AnimationException(
                "Animation transition must connect two different states, got '$from' -> '$to'",
            )
        }
        if (!durationSeconds.isFinite() || durationSeconds < 0f) {
            throw AnimationException(
                "Animation transition '$from' -> '$to' duration must be finite and >= 0, got $durationSeconds",
            )
        }
    }
}

private fun requireParameterName(name: String) {
    if (name.isBlank()) {
        throw AnimationException("Animation condition parameter name must not be blank")
    }
}
