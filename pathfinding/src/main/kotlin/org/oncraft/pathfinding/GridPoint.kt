package org.oncraft.pathfinding

/**
 * Integer cell coordinate used by [GridMap], [GridPathfinder] and [FlowField].
 *
 * Coordinates are zero-based and `y` grows downward, matching screen/tile-map conventions.
 * [GridPoint] is an immutable value; it is safe to use as a map key.
 */
data class GridPoint(val x: Int, val y: Int) {
    override fun toString(): String = "($x,$y)"
}
