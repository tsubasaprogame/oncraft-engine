package org.oncraft.input

/**
 * A logical input layer such as `GAMEPLAY`, `MENU` or `MODAL`.
 *
 * Contexts are explicitly enabled or disabled on [InputActions]. While a context is enabled it owns
 * every control referenced by its bindings and chords; lower-priority enabled contexts do not see
 * those controls. Higher [priority] wins; equal priorities are ordered by [id] for determinism.
 *
 * [enabledByDefault] only seeds [InputActions]; it does not make a context unchangeable.
 *
 * [predicate] is an optional runtime activation rule: on every [InputActions.update] a context is
 * also treated as active when it is not explicitly enabled and `predicate(frame)` returns `true`.
 * Explicit enablement always takes precedence over a predicate. This is the "priority condition"
 * pattern (e.g. a radar overlay that only listens while a toggle control is held) without a full
 * mode switch. Predicates are pure functions of the frame and must be deterministic and
 * side-effect free; they are runtime metadata and are never serialized to JSON.
 *
 * Recommended priorities are deliberately spread out so an overlay can sit between gameplay and a
 * modal: `GAMEPLAY = 0`, `HUD = 100`, `MENU = 1000`, `MODAL = 2000`. Any integer is accepted.
 */
data class InputContext(
    val id: String,
    val priority: Int = GAMEPLAY_PRIORITY,
    val enabledByDefault: Boolean = true,
    val predicate: ((InputFrame) -> Boolean)? = null,
) : Comparable<InputContext> {
    init {
        require(id.isNotBlank()) { "context id must not be blank" }
        require(id == id.trim()) {
            "context id must not have surrounding whitespace: '$id'"
        }
        require(id.none { it.isISOControl() }) {
            "context id must not contain control characters: '$id'"
        }
    }

    override fun compareTo(other: InputContext): Int {
        val byPriority = other.priority.compareTo(priority)
        return if (byPriority != 0) byPriority else id.compareTo(other.id)
    }

    companion object {
        const val GAMEPLAY_PRIORITY: Int = 0
        const val HUD_PRIORITY: Int = 100
        const val MENU_PRIORITY: Int = 1_000
        const val MODAL_PRIORITY: Int = 2_000
    }
}
