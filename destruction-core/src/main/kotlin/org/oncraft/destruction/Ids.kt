package org.oncraft.destruction

/**
 * Stable identifier of a breakable assembly (for example one vehicle).
 *
 * Names are case-sensitive, are not trimmed silently and may not contain ISO control
 * characters. Blank names are rejected.
 */
@JvmInline
value class AssemblyId(val name: String) {
    init {
        requireValidIdName(name, "assembly id")
    }

    override fun toString(): String = name
}

/**
 * Stable identifier of one part inside an assembly.
 *
 * Natural order is lexicographic, which makes ordering independent of insertion order and of
 * hash iteration. Names are case-sensitive and are not trimmed silently.
 */
@JvmInline
value class PartId(val name: String) : Comparable<PartId> {
    init {
        requireValidIdName(name, "part id")
    }

    override fun compareTo(other: PartId): Int = name.compareTo(other.name)

    override fun toString(): String = name
}

private fun requireValidIdName(value: String, kind: String) {
    require(value.isNotEmpty()) { "$kind must not be empty" }
    require(value == value.trim()) { "$kind must not have surrounding whitespace" }
    require(value.none { it.code < 0x20 || it.code == 0x7f }) {
        "$kind must not contain control characters"
    }
}
