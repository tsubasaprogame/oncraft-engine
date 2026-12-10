package org.oncraft.pathfinding

import org.oncraft.core.hex.HexGeometry
import kotlin.math.abs

/**
 * Axial hex coordinate `(q, r)` with cube coordinate `s = -q - r`.
 *
 * This module owns distance and neighbour rules because [HexGeometry] only converts between
 * axial and pixel coordinates. Pixel conversion is delegated to [HexGeometry], so both APIs
 * agree on layout and rounding.
 *
 * Neighbour order in [DIRECTIONS] is fixed and clockwise. It is part of the deterministic
 * tie-breaking contract of [HexPathfinder].
 */
data class HexCoord(val q: Int, val r: Int) {

    /** Cube coordinate `s`; always `-q - r`. */
    val s: Int get() = -q - r

    /** Hex (cube) distance in steps. Symmetric for valid coordinates. */
    fun distanceTo(other: HexCoord): Int {
        val dq = q - other.q
        val dr = r - other.r
        val ds = s - other.s
        return (abs(dq) + abs(dr) + abs(ds)) / 2
    }

    operator fun plus(other: HexCoord): HexCoord = HexCoord(q + other.q, r + other.r)

    /** Neighbour at [directionIndex] in [DIRECTIONS]; index must be in `0..5`. */
    fun neighbor(directionIndex: Int): HexCoord = this + DIRECTIONS[directionIndex]

    /** Pixel centre of this hex using the flat-top layout of [HexGeometry]. */
    fun pixelCenter(size: Float): Pair<Float, Float> = HexGeometry.axialToPixel(q, r, size)

    companion object {
        /** Fixed clockwise neighbour order: east, north-east, north-west, west, south-west, south. */
        val DIRECTIONS: List<HexCoord> = listOf(
            HexCoord(1, 0),
            HexCoord(1, -1),
            HexCoord(0, -1),
            HexCoord(-1, 0),
            HexCoord(-1, 1),
            HexCoord(0, 1),
        )

        /** Inverse of [pixelCenter]; delegates rounding to [HexGeometry]. */
        fun fromPixel(x: Float, y: Float, size: Float): HexCoord {
            val (q, r) = HexGeometry.pixelToAxial(x, y, size)
            return HexCoord(q, r)
        }
    }
}

/**
 * Walkability predicate for an unbounded axial hex world.
 *
 * Unlike [GridMap], a hex world is unbounded, so [HexMap] cannot snapshot every cell. The
 * predicate is consulted during the search and must remain stable for the whole search.
 */
fun interface HexWalkability {
    fun isBlocked(coord: HexCoord): Boolean
}

/** Walkability wrapper for an unbounded axial hex world. */
class HexMap(private val walkability: HexWalkability) {

    fun isBlocked(q: Int, r: Int): Boolean = walkability.isBlocked(HexCoord(q, r))

    fun isBlocked(coord: HexCoord): Boolean = walkability.isBlocked(coord)

    fun isWalkable(coord: HexCoord): Boolean = !isBlocked(coord)

    companion object {
        /** No blocked hexes. */
        val OPEN: HexMap = HexMap { false }

        /** Map whose blocked hexes are exactly [blocked]. Only membership is queried. */
        fun of(blocked: Set<HexCoord>): HexMap = HexMap { it in blocked }
    }
}
