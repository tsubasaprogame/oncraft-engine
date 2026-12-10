package org.oncraft.navmesh

import org.recast4j.detour.MeshData
import org.recast4j.detour.NavMesh
import org.recast4j.detour.NavMeshBuilder
import org.recast4j.detour.NavMeshDataCreateParams
import org.recast4j.detour.NavMeshQuery
import org.recast4j.recast.AreaModification
import org.recast4j.recast.RecastBuilder
import org.recast4j.recast.RecastBuilderConfig
import org.recast4j.recast.RecastConfig
import org.recast4j.recast.RecastConstants
import org.recast4j.recast.geom.SimpleInputGeomProvider

/**
 * Builds a single-tile Detour navmesh from a triangle soup.
 *
 * The input is a flat `FloatArray` of xyz positions and a flat `IntArray` of
 * triangle indices. Winding matters: triangles whose normals point up become
 * walkable, vertical walls block navigation. The builder is deterministic for
 * identical input and configuration.
 */
object NavMeshBuilder {
    private const val WALKABLE_AREA = 1

    fun build(
        vertices: FloatArray,
        indices: IntArray,
        config: NavMeshConfig = NavMeshConfig(),
    ): NavMeshData {
        require(vertices.size >= 9 && vertices.size % 3 == 0) {
            "vertices must contain at least one triangle as xyz triples, got ${vertices.size} floats"
        }
        require(indices.size >= 3 && indices.size % 3 == 0) {
            "indices must contain at least one triangle, got ${indices.size} values"
        }
        val vertexCount = vertices.size / 3
        require(indices.all { it in 0 until vertexCount }) {
            "indices must reference vertices in 0 until $vertexCount"
        }
        validate(config)

        val geometry = SimpleInputGeomProvider(vertices, indices)
        val recastConfig = RecastConfig(
            config.partitionType.toRecast(),
            config.cellSize,
            config.cellHeight,
            config.agentHeight,
            config.agentRadius,
            config.agentMaxClimb,
            // Recast expects the slope limit in degrees (it converts internally).
            config.agentMaxSlopeDegrees,
            config.regionMinSize,
            config.regionMergeSize,
            config.edgeMaxLen,
            config.edgeMaxError,
            config.vertsPerPoly,
            config.detailSampleDist,
            config.detailSampleMaxError,
            AreaModification(WALKABLE_AREA),
        )
        val builderConfig = RecastBuilderConfig(
            recastConfig,
            geometry.meshBoundsMin,
            geometry.meshBoundsMax,
        )
        val result = RecastBuilder().build(geometry, builderConfig)
        val polyMesh = result.mesh
        val detailMesh = result.meshDetail
            ?: error("Recast produced no detail mesh; detail building must stay enabled")

        val params = NavMeshDataCreateParams().apply {
            verts = polyMesh.verts
            vertCount = polyMesh.nverts
            polys = polyMesh.polys
            polyFlags = IntArray(polyMesh.npolys) { WALKABLE_AREA }
            polyAreas = polyMesh.areas
            polyCount = polyMesh.npolys
            nvp = polyMesh.nvp
            detailMeshes = detailMesh.meshes
            detailVerts = detailMesh.verts
            detailVertsCount = detailMesh.nverts
            detailTris = detailMesh.tris
            detailTriCount = detailMesh.ntris
            bmin = polyMesh.bmin
            bmax = polyMesh.bmax
            walkableHeight = config.agentHeight
            walkableRadius = config.agentRadius
            walkableClimb = config.agentMaxClimb
            cs = config.cellSize
            ch = config.cellHeight
            buildBvTree = true
        }
        val meshData: MeshData = NavMeshBuilder.createNavMeshData(params)
            ?: error("Recast produced no navmesh data")
        val navMesh = NavMesh(meshData, polyMesh.nvp, 0)
        val query = NavMeshQuery(navMesh)
        return NavMeshData(navMesh, query, config)
    }

    private fun validate(config: NavMeshConfig) {
        require(config.cellSize.isFinite() && config.cellSize > 0f) {
            "cellSize must be finite and positive"
        }
        require(config.cellHeight.isFinite() && config.cellHeight > 0f) {
            "cellHeight must be finite and positive"
        }
        require(config.agentHeight.isFinite() && config.agentHeight > 0f) {
            "agentHeight must be finite and positive"
        }
        require(config.agentRadius.isFinite() && config.agentRadius > 0f) {
            "agentRadius must be finite and positive"
        }
        require(config.agentMaxClimb.isFinite() && config.agentMaxClimb >= 0f) {
            "agentMaxClimb must be finite and non-negative"
        }
        require(config.agentMaxSlopeDegrees.isFinite() && config.agentMaxSlopeDegrees in 1f..89f) {
            "agentMaxSlopeDegrees must be in 1..89"
        }
        require(config.regionMinSize >= 0 && config.regionMergeSize >= 0) {
            "region sizes must be non-negative"
        }
        require(config.edgeMaxLen.isFinite() && config.edgeMaxLen > 0f) {
            "edgeMaxLen must be finite and positive"
        }
        require(config.edgeMaxError.isFinite() && config.edgeMaxError >= 0f) {
            "edgeMaxError must be finite and non-negative"
        }
        require(config.vertsPerPoly in 3..12) {
            "vertsPerPoly must be in 3..12"
        }
        require(config.detailSampleDist.isFinite() && config.detailSampleDist >= 0f) {
            "detailSampleDist must be finite and non-negative"
        }
        require(config.detailSampleMaxError.isFinite() && config.detailSampleMaxError >= 0f) {
            "detailSampleMaxError must be finite and non-negative"
        }
    }

    private fun NavPartitionType.toRecast(): RecastConstants.PartitionType = when (this) {
        NavPartitionType.WATERSHED -> RecastConstants.PartitionType.WATERSHED
        NavPartitionType.MONOTONE -> RecastConstants.PartitionType.MONOTONE
        NavPartitionType.LAYERS -> RecastConstants.PartitionType.LAYERS
    }
}
