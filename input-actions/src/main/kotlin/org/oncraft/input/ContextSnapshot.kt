package org.oncraft.input

/**
 * Immutable snapshot of which input contexts were enabled at a point in time.
 *
 * Captured by [InputActions.pushContexts] and restored by [InputActions.popContexts]. It lets a
 * UI layer save the context state when it opens a nested screen (menu over gameplay over HUD) and
 * restore it on close without tracking individual `enableContext`/`disableContext` calls.
 *
 * Snapshots are value objects: they are created only by [InputActions], compare by content, and are
 * safe to hold across ticks. Predicate-driven activation is **not** part of a snapshot, because it
 * is derived from the current frame rather than from persistent enabled state; restoring a snapshot
 * never changes which contexts a predicate would activate.
 *
 * The covered context ids are stored in a canonical (lexicographically sorted) order so iteration
 * is deterministic.
 */
class ContextSnapshot internal constructor(
    private val enabledById: Map<String, Boolean>,
) {
    /** Number of contexts covered by this snapshot. */
    val size: Int get() = enabledById.size

    /** Covered context ids in lexicographic order. */
    val contextIds: List<String> get() = enabledById.keys.sorted()

    /** True when [id] was enabled in the snapshot. Unknown ids are rejected. */
    fun isEnabled(id: String): Boolean {
        if (!enabledById.containsKey(id)) {
            inputFailure(InputErrorCode.UNKNOWN_CONTEXT, "Unknown context '$id' in context snapshot")
        }
        return enabledById[id] == true
    }

    internal fun enabledEntries(): Map<String, Boolean> = enabledById

    override fun toString(): String =
        "ContextSnapshot(${enabledById.keys.sorted().joinToString { id -> "$id=${enabledById[id]}" }})"

    companion object {
        internal fun of(enabled: Map<String, Boolean>): ContextSnapshot =
            ContextSnapshot(immutableMap(enabled))
    }
}