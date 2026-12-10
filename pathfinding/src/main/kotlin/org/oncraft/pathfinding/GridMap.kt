package org.oncraft.pathfinding

/**
 * Typed walkability predicate for [GridMap].
 *
 * Implementations must be cheap and side-effect free. Coordinates outside the map are not
 * passed to the predicate by [GridMap]; it treats them as blocked. A fun interface is used so
 * callers can pass a lambda: `GridMap(16, 16) { x, y -> x == 0 && y == 0 }`.
 */
fun interface Walkability {
    /** Returns `true` if [x], [y] cannot be entered. */
    fun isBlocked(x: Int, y: Int): Boolean

    companion object {
        /** Everything is walkable. */
        val OPEN: Walkability = Walkability { _, _ -> false }
    }
}

/**
 * Immutable rectangular grid map.
 *
 * [width] and [height] must be positive and `width * height` must fit into a JVM array. The
 * walkability predicate is evaluated exactly once for every cell while the map is constructed
 * and the result is copied into a private bitmap. Later changes to the caller's state therefore
 * cannot change the map, and all searches on the same instance see the same cells.
 *
 * Coordinates are zero-based; `y` grows downward. Out-of-bounds cells are reported as blocked
 * by [isBlocked] and as not walkable by [isWalkable].
 */
class GridMap(
    val width: Int,
    val height: Int,
    walkability: Walkability,
) {
    private val blocked: BooleanArray

    init {
        require(width > 0) { "width must be positive, was $width" }
        require(height > 0) { "height must be positive, was $height" }
        val cells = width.toLong() * height.toLong()
        require(cells <= Int.MAX_VALUE.toLong()) {
            "grid is too large: $width x $height exceeds Int.MAX_VALUE cells"
        }
        val array = BooleanArray(cells.toInt())
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                array[row + x] = walkability.isBlocked(x, y)
            }
        }
        blocked = array
    }

    /** Number of cells, `width * height`. */
    val cellCount: Int get() = blocked.size

    fun inBounds(x: Int, y: Int): Boolean = x in 0 until width && y in 0 until height

    fun inBounds(point: GridPoint): Boolean = inBounds(point.x, point.y)

    /** True when the cell is outside the map or explicitly blocked. */
    fun isBlocked(x: Int, y: Int): Boolean = !inBounds(x, y) || blocked[y * width + x]

    fun isBlocked(point: GridPoint): Boolean = isBlocked(point.x, point.y)

    /** True only for in-bounds cells that are not blocked. */
    fun isWalkable(x: Int, y: Int): Boolean = inBounds(x, y) && !blocked[y * width + x]

    fun isWalkable(point: GridPoint): Boolean = isWalkable(point.x, point.y)

    /** Linear index of an in-bounds point, `y * width + x`. */
    fun indexOf(point: GridPoint): Int {
        require(inBounds(point)) { "point is outside the map: $point" }
        return point.y * width + point.x
    }

    /** Converts a linear index in `0 until cellCount` back to a point. */
    fun pointAt(index: Int): GridPoint {
        require(index in blocked.indices) { "index out of range: $index" }
        return GridPoint(index % width, index / width)
    }

    companion object {
        /** A map with no blocked cells. */
        fun open(width: Int, height: Int): GridMap = GridMap(width, height, Walkability.OPEN)

        /**
         * A map whose blocked cells are taken from [blocked]. Only membership is queried, so the
         * set iteration order never affects the result.
         */
        fun of(width: Int, height: Int, blocked: Set<GridPoint>): GridMap =
            GridMap(width, height) { x, y -> GridPoint(x, y) in blocked }
    }
}
