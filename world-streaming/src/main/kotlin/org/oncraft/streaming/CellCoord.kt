package org.oncraft.streaming

import kotlin.math.abs
import kotlin.math.floor

/**
 * Identity of one square cell on the horizontal world plane.
 *
 * Cells are addressed by integer [x]/[z] indices. Natural ordering is `x` ascending, then `z`
 * ascending; every list exposed by the streaming module follows that order unless a documented
 * distance priority applies. This is the canonical `CellId` / `CellKey`.
 *
 * ### Vertical layers
 *
 * The current contract is 2D on purpose. A later 3D extension can add a `layer: Int` field (or a
 * separate `CellLayer` key) without changing the ring or adapter model; the streamer, config and
 * [CellSource] are all parameterised by this coordinate type, so no engine-wide migration is
 * needed. Until then the world plane is the only streaming axis.
 */
data class CellCoord(val x: Long, val z: Long) : Comparable<CellCoord> {

    override fun compareTo(other: CellCoord): Int {
        val byX = x.compareTo(other.x)
        return if (byX != 0) byX else z.compareTo(other.z)
    }

    operator fun plus(other: CellCoord): CellCoord = CellCoord(x + other.x, z + other.z)

    operator fun minus(other: CellCoord): CellCoord = CellCoord(x - other.x, z - other.z)

    /** Returns a coordinate offset by [dx] cells on X and [dz] cells on Z. */
    fun offset(dx: Long, dz: Long): CellCoord = CellCoord(x + dx, z + dz)

    /** Chebyshev (king-move) distance in cells. Use this for square rings. */
    fun chebyshevDistance(other: CellCoord): Long {
        val dx = abs(x - other.x)
        val dz = abs(z - other.z)
        return maxOf(dx, dz)
    }

    /** Manhattan distance in cells. Diagnostic/helper only; rings use Chebyshev distance. */
    fun manhattanDistance(other: CellCoord): Long = abs(x - other.x) + abs(z - other.z)

    /** Four orthogonal neighbours, sorted by natural cell order. */
    fun neighbors4(): List<CellCoord> = listOf(
        CellCoord(x - 1, z),
        CellCoord(x + 1, z),
        CellCoord(x, z - 1),
        CellCoord(x, z + 1),
    ).sorted()

    /** Eight surrounding cells (the radius-1 ring), sorted by natural cell order. */
    fun neighbors8(): List<CellCoord> = ring(1)

    /**
     * Cells exactly [radius] Chebyshev steps away, sorted by natural cell order.
     *
     * `ring(0)` is the cell itself. A radius-`r` ring contains `8 * r` cells for `r > 0`.
     */
    fun ring(radius: Int): List<CellCoord> {
        require(radius >= 0) { "Ring radius must be non-negative: $radius" }
        if (radius == 0) return listOf(this)

        val r = radius.toLong()
        val cells = ArrayList<CellCoord>(radius * 8)
        var dx = -r
        while (dx <= r) {
            cells.add(CellCoord(x + dx, z - r))
            cells.add(CellCoord(x + dx, z + r))
            dx += 1
        }
        var dz = -r + 1
        while (dz < r) {
            cells.add(CellCoord(x - r, z + dz))
            cells.add(CellCoord(x + r, z + dz))
            dz += 1
        }
        cells.sort()
        return cells
    }

    /**
     * All cells within [radius] Chebyshev steps, including the centre, sorted by natural order.
     *
     * This is the square streaming region used by the load and retain radii.
     */
    fun disk(radius: Int): List<CellCoord> {
        require(radius >= 0) { "Disk radius must be non-negative: $radius" }

        val r = radius.toLong()
        val cells = ArrayList<CellCoord>((2 * radius + 1) * (2 * radius + 1))
        var dz = -r
        while (dz <= r) {
            var dx = -r
            while (dx <= r) {
                cells.add(CellCoord(x + dx, z + dz))
                dx += 1
            }
            dz += 1
        }
        cells.sort()
        return cells
    }

    companion object {
        /**
         * Converts a world-plane position to its cell using floor semantics.
         *
         * Negative coordinates round away from zero: with `cellSizeMeters = 10`,
         * `x = -0.1` maps to cell `-1`, `x = -10.0` maps to cell `-1` (the exact boundary belongs
         * to the lower cell), and `x = -10.1` maps to cell `-2`. This is deliberately not
         * truncation, which would fold `-0.1` and `0.1` into the same cell.
         */
        fun fromWorld(x: Double, z: Double, cellSizeMeters: Double): CellCoord {
            require(cellSizeMeters.isFinite() && cellSizeMeters > 0.0) {
                "cellSizeMeters must be finite and positive: $cellSizeMeters"
            }
            require(x.isFinite() && z.isFinite()) {
                "World position must be finite: ($x, $z)"
            }
            return CellCoord(
                floor(x / cellSizeMeters).toLong(),
                floor(z / cellSizeMeters).toLong(),
            )
        }
    }
}

/** Alias emphasising that [CellCoord] is the stable identity used in maps and requests. */
typealias CellId = CellCoord

/** Alias matching the "cell key" wording used by streaming adapters. */
typealias CellKey = CellCoord
