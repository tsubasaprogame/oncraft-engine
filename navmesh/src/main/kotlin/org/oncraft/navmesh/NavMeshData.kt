package org.oncraft.navmesh

import org.recast4j.detour.NavMesh
import org.recast4j.detour.NavMeshQuery

/**
 * An immutable single-tile navmesh plus its reusable Detour query object.
 *
 * Recast4j objects are plain JVM objects (no native resources), so this type
 * does not need to be closed. A single [NavMeshQuery] is stateful and therefore
 * not thread-safe: use one pathfinder per simulation thread.
 */
class NavMeshData internal constructor(
    val navMesh: NavMesh,
    val query: NavMeshQuery,
    val config: NavMeshConfig,
) {
    /** Path/ray/nearest-point queries over this mesh. */
    val pathfinder: NavMeshPathfinder by lazy(LazyThreadSafetyMode.NONE) { NavMeshPathfinder(this) }
}
