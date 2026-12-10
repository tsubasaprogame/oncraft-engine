package org.oncraft.streaming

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
    fun chebyshevDistance(other: CellCoord): Long =
        maxOf(absoluteDifference(x, other.x), absoluteDifference(z, other.z))

    /** Manhattan distance in cells. Diagnostic/helper only; rings use Chebyshev distance. */
    fun manhattanDistance(other: CellCoord): Long {
        val dx = absoluteDifference(x, other.x)
        val dz = absoluteDifference(z, other.z)
        val sum = dx + dz
        // Saturate instead of wrapping when the true distance exceeds Long.MAX_VALUE.
        return if (sum < 0L) Long.MAX_VALUE else sum
    }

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

        val capacity = radius.toLong() * 8L
        require(capacity <= Int.MAX_VALUE.toLong()) { "Ring radius is too large: $radius" }
        val r = radius.toLong()
        val cells = ArrayList<CellCoord>(capacity.toInt())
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

        val side = 2L * radius + 1L
        require(side <= Int.MAX_VALUE.toLong() / side) {
            "Disk radius is too large for an in-memory region: $radius"
        }
        val r = radius.toLong()
        val cells = ArrayList<CellCoord>((side * side).toInt())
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

/**
 * Absolute difference between two longs, saturated at [Long.MAX_VALUE].
 *
 * Plain `abs(a - b)` wraps for coordinates at opposite ends of the `Long` range and can even yield
 * a negative distance. Saturation keeps sorting and region math monotonic for pathological input
 * while leaving every ordinary coordinate unchanged.
 */
private fun absoluteDifference(a: Long, b: Long): Long {
    if (a == b) return 0L
    return if (a > b) {
        val difference = a - b
        if (difference < 0L) Long.MAX_VALUE else difference
    } else {
        val difference = b - a
        if (difference < 0L) Long.MAX_VALUE else difference
    }
}

/** Alias emphasising that [CellCoord] is the stable identity used in maps and requests. */
typealias CellId = CellCoord

/** Alias matching the "cell key" wording used by streaming adapters. */
typealias CellKey = CellCoord
