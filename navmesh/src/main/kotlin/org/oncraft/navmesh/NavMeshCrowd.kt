package org.oncraft.navmesh

import org.recast4j.detour.DefaultQueryFilter
import org.recast4j.detour.crowd.Crowd
import org.recast4j.detour.crowd.CrowdAgent
import org.recast4j.detour.crowd.CrowdAgentParams
import org.recast4j.detour.crowd.CrowdConfig

/** Per-agent movement parameters. Defaults are walking NPCs/RTS units. */
data class NavCrowdAgentConfig(
    val radius: Float = 0.5f,
    val height: Float = 1.8f,
    val maxAcceleration: Float = 8f,
    val maxSpeed: Float = 3.5f,
    val separationWeight: Float = 1f,
) {
    init {
        require(radius > 0f && height > 0f) { "Agent radius and height must be positive" }
        require(maxAcceleration > 0f && maxSpeed > 0f) { "Agent acceleration and speed must be positive" }
        require(separationWeight >= 0f) { "separationWeight must be non-negative" }
    }
}

/**
 * Deterministic Detour crowd: agents path over the navmesh and avoid each other.
 *
 * The wrapper is single-threaded and tick-driven, like the rest of the engine's
 * simulation foundations. Agent ids are local and stable for the wrapper's
 * lifetime.
 */
class NavMeshCrowd(
    private val data: NavMeshData,
    maxAgentRadius: Float = (data.config.agentRadius * 2f).coerceAtLeast(0.5f),
) {
    private val crowd = Crowd(CrowdConfig(maxAgentRadius), data.navMesh)
    private val filter = DefaultQueryFilter()
    private val agents = LinkedHashMap<Int, CrowdAgent>()
    private var nextAgentId = 0

    val agentCount: Int get() = agents.size

    /** Adds an agent at [position] and returns its stable local id. */
    fun addAgent(
        position: NavVec3,
        config: NavCrowdAgentConfig = NavCrowdAgentConfig(
            radius = data.config.agentRadius,
            height = data.config.agentHeight,
        ),
    ): Int {
        val params = CrowdAgentParams().apply {
            radius = config.radius
            height = config.height
            maxAcceleration = config.maxAcceleration
            maxSpeed = config.maxSpeed
            collisionQueryRange = config.radius * 12f
            pathOptimizationRange = config.radius * 30f
            separationWeight = config.separationWeight
            updateFlags = CrowdAgentParams.DT_CROWD_ANTICIPATE_TURNS or
                CrowdAgentParams.DT_CROWD_OBSTACLE_AVOIDANCE or
                CrowdAgentParams.DT_CROWD_SEPARATION or
                CrowdAgentParams.DT_CROWD_OPTIMIZE_VIS or
                CrowdAgentParams.DT_CROWD_OPTIMIZE_TOPO
            obstacleAvoidanceType = 3
            queryFilterType = 0
        }
        val agent = crowd.addAgent(position.toFloatArray(), params)
            ?: error("Detour refused to add a crowd agent at $position")
        val id = nextAgentId++
        agents[id] = agent
        return id
    }

    /** Requests a move to [target]; returns false when the target is off the navmesh. */
    fun requestMoveTarget(agentId: Int, target: NavVec3): Boolean {
        val agent = agents[agentId] ?: return false
        val nearest = data.query.findNearestPoly(
            target.toFloatArray(),
            floatArrayOf(2f, 4f, 2f),
            filter,
        )
        if (nearest.failed()) return false
        val nearestPoly = nearest.result
        if (nearestPoly.nearestRef == 0L) return false
        return crowd.requestMoveTarget(agent, nearestPoly.nearestRef, nearestPoly.nearestPos)
    }

    /** Advances the crowd by [deltaSeconds] (call once per fixed simulation tick). */
    fun update(deltaSeconds: Float) {
        require(deltaSeconds.isFinite() && deltaSeconds > 0f) {
            "deltaSeconds must be finite and positive"
        }
        crowd.update(deltaSeconds, null)
    }

    fun position(agentId: Int): NavVec3? = agents[agentId]?.let { NavVec3.from(it.npos) }

    fun velocity(agentId: Int): NavVec3? = agents[agentId]?.let { NavVec3.from(it.vel) }

    fun removeAgent(agentId: Int): Boolean {
        val agent = agents.remove(agentId) ?: return false
        crowd.removeAgent(agent)
        return true
    }
}
