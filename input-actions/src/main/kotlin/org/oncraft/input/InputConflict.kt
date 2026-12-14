package org.oncraft.input

/**
 * Kind of a statically detectable binding conflict reported by [InputMap.findConflicts].
 *
 * Conflicts are a map-level smell, not a runtime error: the resolver still produces deterministic
 * results for every conflict kind, but a conflict usually means a mapping mistake or an
 * unintended ambiguity that a rebinding UI should surface.
 */
enum class InputConflictKind {
    /**
     * One button control feeds two or more distinct actions inside a single context.
     *
     * Axis controls are deliberately exempt: an axis may legitimately drive several actions in one
     * context (for example forward and backward from the same stick axis with opposite
     * inversion), and the resolver combines their contributions by value.
     */
    AMBIGUOUS_CONTROL,

    /** Two or more chords inside a single context use the same set of controls. */
    CHORD_OVERLAP,
}

/**
 * How [InputProfile.applyTo] resolves a conflict introduced by a user override.
 *
 * [REPLACE] mirrors the auto-removal performed by mature console-style remappers: the overridden
 * action wins and the conflicting binding of the other action in the same context is dropped.
 * [REJECT] fails the merge instead, which is the strict behaviour used by settings UIs that want
 * the user to resolve the clash manually.
 */
enum class ConflictResolution {
    /** Keep the override; remove the other action's conflicting bindings in that context. */
    REPLACE,

    /** Fail the merge with [InputErrorCode.CONFLICT]. */
    REJECT,
}

/**
 * One statically detectable binding conflict.
 *
 * [controls] are the controls involved, sorted by [InputControl.stableId]; for [AMBIGUOUS_CONTROL]
 * this list holds exactly one control. [actions] are the affected actions, sorted lexicographically
 * and deduplicated; an action with several sensitivity variants counts once.
 *
 * Instances are immutable value objects with a canonical shape: constructing one with unsorted or
 * duplicated [controls]/[actions] is rejected, so every conflict produced by
 * [InputMap.findConflicts] (and any conflict constructed by callers) is directly comparable.
 */
data class InputConflict(
    val kind: InputConflictKind,
    val contextId: String,
    val controls: List<InputControl>,
    val actions: List<ActionId>,
) {
    init {
        require(controls.isNotEmpty()) { "a conflict must involve at least one control" }
        require(controls == controls.sorted()) { "conflict controls must be sorted by stableId" }
        require(controls.size == controls.distinct().size) { "conflict controls must be distinct" }
        require(actions == actions.sorted()) { "conflict actions must be sorted" }
        require(actions.size == actions.distinct().size) { "conflict actions must be distinct" }
    }

    /** Human-readable one-line description; diagnostic only, not a machine format. */
    val message: String
        get() = when (kind) {
            InputConflictKind.AMBIGUOUS_CONTROL ->
                "Control '${controls.single().stableId}' in context '$contextId' is bound to " +
                    "actions [${actions.joinToString(", ") { it.name }}]"

            InputConflictKind.CHORD_OVERLAP ->
                "Chord [${controls.joinToString(" + ") { it.stableId }}] in context '$contextId' " +
                    "is bound to actions [${actions.joinToString(", ") { it.name }}]"
        }

    /** Stable single-line form for logs and golden tests. */
    fun toText(): String = buildString {
        append(kind.name.lowercase())
        append(" context=").append(contextId)
        append(" controls=[").append(controls.joinToString(", ") { it.stableId }).append("]")
        append(" actions=[").append(actions.joinToString(", ") { it.name }).append("]")
    }
}

/**
 * Strategy used by [InputProfile.applyTo] for conflicts introduced by user overrides.
 *
 * Implemented as a function interface so callers can pass a lambda; the module itself only uses
 * [ConflictResolution.REPLACE] as the default.
 */
fun interface ConflictResolver {
    /** Decides how [conflict] should be resolved during a profile merge. */
    fun resolve(conflict: InputConflict): ConflictResolution
}