package org.oncraft.input

/**
 * Stable, genre-neutral action identifier such as `ActionId("move.forward")`.
 *
 * Ids are non-blank, carry no surrounding whitespace and contain no ISO control characters. Action
 * ids are ordered lexicographically, so diagnostics and multi-binding resolution have a stable
 * order. They are intentionally plain names: an RPG, racing game, RTS, roguelike, flight model or
 * menu layer supplies its own vocabulary.
 */
@JvmInline
value class ActionId(val name: String) : Comparable<ActionId> {
    init {
        require(name.isNotBlank()) { "action id must not be blank" }
        require(name == name.trim()) {
            "action id must not have surrounding whitespace: '$name'"
        }
        require(name.none { it.isISOControl() }) {
            "action id must not contain control characters: '$name'"
        }
    }

    override fun compareTo(other: ActionId): Int = name.compareTo(other.name)

    override fun toString(): String = name
}
