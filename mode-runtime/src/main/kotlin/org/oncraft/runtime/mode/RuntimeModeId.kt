package org.oncraft.runtime.mode

/**
 * Stable identity of one runtime mode.
 *
 * Ids are compared and sorted by their exact [name]. The constructor rejects a
 * blank name and names with leading or trailing whitespace, so registered mode
 * maps never contain two visually identical keys that sort differently.
 *
 * ```kotlin
 * val shooter = RuntimeModeId("SHOOTER")
 * val pocket = RuntimeModeId("POCKET_WORLD")
 * ```
 */
data class RuntimeModeId(
    val name: String,
) : Comparable<RuntimeModeId> {

    init {
        if (name.isBlank()) {
            throw ModeException(
                ModeErrorCode.INVALID_MODE_ID,
                "Runtime mode id must not be blank",
            )
        }
        if (name != name.trim()) {
            throw ModeException(
                ModeErrorCode.INVALID_MODE_ID,
                "Runtime mode id must not have surrounding whitespace: '$name'",
            )
        }
    }

    override fun compareTo(other: RuntimeModeId): Int = name.compareTo(other.name)

    override fun toString(): String = name
}
