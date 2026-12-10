package org.oncraft.streaming.ocpk

import org.oncraft.streaming.CellCoord

/**
 * Error raised by the OCPK cell-pack convention: bad entry ids, malformed payloads or payloads
 * that do not match the cell they were stored under.
 */
class CellPackFormatException(message: String, cause: Throwable? = null) :
    RuntimeException(message, cause)

/** A parsed `cell/<x>/<z>/lod<lod>` entry id. */
data class CellEntryRef(
    val coord: CellCoord,
    val lod: Int,
) {
    init {
        if (lod < 0) throw CellPackFormatException("cell LOD must be non-negative: $lod")
    }
}

/**
 * Canonical v1 entry id for a cell payload:
 *
 * ```text
 * cell/<x>/<z>/lod<lod>
 * ```
 *
 * Coordinates are decimal `Long` values; only `0` may start with a zero, and negative values use
 * a single leading `-` (`-1`, never `-01` or `-0`). LOD is a non-negative decimal integer with the
 * same zero rule. The id is ASCII, so OCPK's unsigned UTF-8 ordering matches plain string order.
 */
object CellEntryId {
    const val PREFIX: String = "cell"

    private val COORDINATE = Regex("-?(0|[1-9][0-9]*)")
    private val LOD = Regex("(0|[1-9][0-9]*)")

    /** Formats [coord] and [lod] as the canonical entry id. */
    fun format(coord: CellCoord, lod: Int): String {
        if (lod < 0) throw CellPackFormatException("cell LOD must be non-negative: $lod")
        return "$PREFIX/${coord.x}/${coord.z}/lod$lod"
    }

    /** Parses [id] or returns `null` when it is not a canonical v1 cell entry id. */
    fun parse(id: String): CellEntryRef? {
        val parts = id.split('/')
        if (parts.size != 4 || parts[0] != PREFIX) return null
        if (!isCanonicalCoordinate(parts[1]) || !isCanonicalCoordinate(parts[2])) return null
        if (!parts[3].startsWith("lod")) return null

        val lodText = parts[3].substring(3)
        if (!LOD.matches(lodText)) return null

        val x = parts[1].toLongOrNull() ?: return null
        val z = parts[2].toLongOrNull() ?: return null
        val lod = lodText.toIntOrNull() ?: return null
        return CellEntryRef(CellCoord(x, z), lod)
    }

    /** Parses [id] or throws [CellPackFormatException]. */
    fun requireParse(id: String): CellEntryRef =
        parse(id) ?: throw CellPackFormatException("invalid cell entry id '$id'")

    fun isValid(id: String): Boolean = parse(id) != null

    private fun isCanonicalCoordinate(text: String): Boolean {
        if (!COORDINATE.matches(text)) return false
        // `-0` is a second spelling of zero and is not canonical.
        return text != "-0"
    }
}
