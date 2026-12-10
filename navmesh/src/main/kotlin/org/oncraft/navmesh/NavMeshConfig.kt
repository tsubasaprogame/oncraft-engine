package org.oncraft.navmesh

/** Recast region-partitioning algorithm. Monotone is the cheapest deterministic default. */
enum class NavPartitionType { WATERSHED, MONOTONE, LAYERS }

/**
 * Build parameters for a single-tile navmesh.
 *
 * Defaults target a human-sized character in a 0.25–0.3 m voxel grid. All
 * values are validated in [NavMeshBuilder.build].
 */
data class NavMeshConfig(
    val cellSize: Float = 0.3f,
    val cellHeight: Float = 0.2f,
    val agentHeight: Float = 2.0f,
    val agentRadius: Float = 0.6f,
    val agentMaxClimb: Float = 0.9f,
    val agentMaxSlopeDegrees: Float = 45f,
    val regionMinSize: Int = 8,
    val regionMergeSize: Int = 20,
    val edgeMaxLen: Float = 12f,
    val edgeMaxError: Float = 1.3f,
    val vertsPerPoly: Int = 6,
    val detailSampleDist: Float = 6f,
    val detailSampleMaxError: Float = 1f,
    val partitionType: NavPartitionType = NavPartitionType.MONOTONE,
)
