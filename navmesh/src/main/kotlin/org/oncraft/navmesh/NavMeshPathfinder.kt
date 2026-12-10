package org.oncraft.navmesh

import org.recast4j.detour.DefaultQueryFilter
import org.recast4j.detour.FindNearestPolyResult
import org.recast4j.detour.NavMeshQuery
import org.recast4j.detour.Status

/** Outcome of a navmesh path request. */
enum class NavPathStatus { FOUND, PARTIAL, FAILED }

/** A path over the navmesh. [points] includes the projected start and end points. */
data class NavMeshPath(
    val status: NavPathStatus,
    val points: List<NavVec3>,
)

/** A walkability ray hit: fraction `0..1` along the requested segment and the hit point. */
data class NavRaycast(
    val fraction: Float,
    val point: NavVec3,
    val normal: NavVec3,
)

/**
 * Nearest-point, path, ray and random-point queries over a [NavMeshData].
 *
 * A Detour query object is stateful, so one instance must stay on one
 * simulation thread. All methods are deterministic for identical inputs.
 */
class NavMeshPathfinder internal constructor(
    private val data: NavMeshData,
) {
    private val filter = DefaultQueryFilter()

    /** Projects [point] onto the closest navmesh polygon, or null when none is near. */
    fun closestPoint(
        point: NavVec3,
        halfExtents: NavVec3 = DEFAULT_EXTENTS,
    ): NavVec3? {
        val nearest = nearestPoly(point, halfExtents) ?: return null
        val result = data.query.closestPointOnPoly(nearest.nearestRef, point.toFloatArray())
        if (result.failed()) return null
        return NavVec3.from(result.result.closest)
    }

    /** Finds the nearest navmesh point to [point], or null when the query fails. */
    fun nearestPoint(
        point: NavVec3,
        halfExtents: NavVec3 = DEFAULT_EXTENTS,
    ): NavVec3? = nearestPoly(point, halfExtents)?.let { NavVec3.from(it.nearestPos) }

    /**
     * Finds a path between [start] and [end].
     *
     * The endpoints are first projected onto the navmesh. A partial path is
     * returned as [NavPathStatus.PARTIAL] instead of being silently treated as
     * a complete route.
     */
    fun findPath(
        start: NavVec3,
        end: NavVec3,
        maxPoints: Int = DEFAULT_MAX_POINTS,
    ): NavMeshPath {
        require(maxPoints > 1) { "maxPoints must be greater than one" }
        val startNearest = nearestPoly(start, DEFAULT_EXTENTS)
            ?: return NavMeshPath(NavPathStatus.FAILED, emptyList())
        val endNearest = nearestPoly(end, DEFAULT_EXTENTS)
            ?: return NavMeshPath(NavPathStatus.FAILED, emptyList())

        val corridor = data.query.findPath(
            startNearest.nearestRef,
            endNearest.nearestRef,
            startNearest.nearestPos,
            endNearest.nearestPos,
            filter,
        )
        if (corridor.failed()) {
            return NavMeshPath(NavPathStatus.FAILED, emptyList())
        }
        val polygonPath = corridor.result
        if (polygonPath.isEmpty()) {
            return NavMeshPath(NavPathStatus.FAILED, emptyList())
        }

        val straight = data.query.findStraightPath(
            startNearest.nearestPos,
            endNearest.nearestPos,
            polygonPath,
            maxPoints,
            0,
        )
        if (straight.failed()) {
            return NavMeshPath(NavPathStatus.FAILED, emptyList())
        }
        val points = straight.result.map { NavVec3.from(it.pos) }
        if (points.isEmpty()) {
            return NavMeshPath(NavPathStatus.FAILED, emptyList())
        }
        val status = if (
            corridor.status == Status.PARTIAL_RESULT ||
            straight.status == Status.PARTIAL_RESULT
        ) {
            NavPathStatus.PARTIAL
        } else {
            NavPathStatus.FOUND
        }
        return NavMeshPath(status, points)
    }

    /**
     * Casts a walkability ray from [start] to [end].
     *
     * Returns null when the ray stays on walkable ground. A hit means the
     * segment crosses a wall/ledge; [NavRaycast.fraction] is the blocked
     * fraction of the segment.
     */
    fun raycast(start: NavVec3, end: NavVec3): NavRaycast? {
        val startNearest = nearestPoly(start, DEFAULT_EXTENTS) ?: return null
        val result = data.query.raycast(
            startNearest.nearestRef,
            startNearest.nearestPos,
            end.toFloatArray(),
            filter,
            0,
            0L,
        )
        if (result.failed()) return null
        val hit = result.result
        val fraction = hit.t
        if (!fraction.isFinite() || fraction < 0f || fraction > 1f) return null
        val point = NavVec3(
            start.x + (end.x - start.x) * fraction,
            start.y + (end.y - start.y) * fraction,
            start.z + (end.z - start.z) * fraction,
        )
        val normal = NavVec3.from(hit.hitNormal)
        return NavRaycast(fraction, point, normal)
    }

    /** Deterministic random walkable point; [seed] makes the result reproducible. */
    fun randomPoint(seed: Long): NavVec3? {
        val result = data.query.findRandomPoint(filter, NavMeshQuery.FRand(seed))
        if (result.failed()) return null
        return NavVec3.from(result.result.randomPt)
    }

    private fun nearestPoly(
        point: NavVec3,
        halfExtents: NavVec3,
    ): FindNearestPolyResult? {
        require(halfExtents.x > 0f && halfExtents.y > 0f && halfExtents.z > 0f) {
            "halfExtents must be positive"
        }
        val result = data.query.findNearestPoly(
            point.toFloatArray(),
            halfExtents.toFloatArray(),
            filter,
        )
        if (result.failed()) return null
        val nearest = result.result
        if (nearest.nearestRef == 0L) return null
        return nearest
    }

    companion object {
        private const val DEFAULT_MAX_POINTS = 256
        private val DEFAULT_EXTENTS = NavVec3(4f, 8f, 4f)
    }
}
