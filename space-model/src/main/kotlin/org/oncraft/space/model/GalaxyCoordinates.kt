package org.oncraft.space.model

/**
 * Double-precision 2D coordinates for inter-system (galaxy map) positions.
 * Values are typically in light-years (e.g., 4.0, 12.5).
 * NOT to be confused with entity-model Coordinates (Int, in-system).
 */
data class GalaxyCoordinates(
    val x: Double,
    val y: Double
)
