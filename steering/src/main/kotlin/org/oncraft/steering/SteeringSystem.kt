package org.oncraft.steering

/**
 * Fixed-step integrator for steering forces.
 *
 * The caller owns time: pass an integer [deltaTicks] count and construct the system with
 * [tickSeconds]. Only the product `deltaTicks * tickSeconds` is used, so a caller running at
 * 60 Hz uses `tickSeconds = 1.0 / 60.0` and steps once per frame. No wall clock is read.
 *
 * Integration per step:
 * ```
 * force   = clamp(forceProvider(agent, snapshot), agent.maxForce)
 * accel   = force / agent.mass
 * velocity = clamp(agent.velocity + accel * dt, agent.maxSpeed)
 * position = agent.position + velocity * dt
 * ```
 *
 * Agents are processed in ascending [SteeringAgent.id] order against the same immutable
 * snapshot, so the update is simultaneous and independent of caller list order.
 */
class SteeringSystem(
    val tickSeconds: Double = 1.0,
) {
    init {
        SteeringMath.finitePositive(tickSeconds, "tickSeconds")
    }

    var tick: Long = 0L
        private set

    fun step(
        agents: List<SteeringAgent>,
        deltaTicks: Int,
        forceProvider: (SteeringAgent, List<SteeringAgent>) -> SteeringVec2,
    ): List<SteeringAgent> {
        SteeringMath.nonNegativeInt(deltaTicks, "deltaTicks")
        val ordered = orderedAgents(agents)
        if (deltaTicks == 0) return ordered

        val dt = deltaTicks.toDouble() * tickSeconds
        val next = ArrayList<SteeringAgent>(ordered.size)
        for (agent in ordered) {
            val force = forceProvider(agent, ordered).limited(agent.maxForce)
            val acceleration = force.scale(1.0 / agent.mass)
            val velocity = (agent.velocity + acceleration.scale(dt)).limited(agent.maxSpeed)
            val position = agent.position + velocity.scale(dt)
            next.add(agent.copy(position = position, velocity = velocity))
        }
        tick = SteeringMath.addTicks(tick, deltaTicks)
        return next
    }

    companion object {
        /** Returns agents sorted by id and rejects duplicate ids. */
        fun orderedAgents(agents: List<SteeringAgent>): List<SteeringAgent> {
            var alreadySorted = true
            for (i in 1 until agents.size) {
                if (agents[i - 1].id > agents[i].id) {
                    alreadySorted = false
                    break
                }
            }
            if (alreadySorted) {
                for (i in 1 until agents.size) {
                    require(agents[i - 1].id != agents[i].id) {
                        "duplicate agent id: ${agents[i].id}"
                    }
                }
                return agents.toList()
            }

            val ordered = agents.sortedBy { it.id }
            for (i in 1 until ordered.size) {
                require(ordered[i - 1].id != ordered[i].id) {
                    "duplicate agent id: ${ordered[i].id}"
                }
            }
            return ordered
        }
    }
}

/**
 * Mutable agent container for callers that do not want to manage the list themselves.
 *
 * Storage is always sorted by id. [tick] advances by the explicit `deltaTicks`; a failed step
 * leaves the world unchanged because [SteeringSystem.step] is computed before replacement.
 */
class SteeringWorld(
    val system: SteeringSystem = SteeringSystem(),
    initialAgents: List<SteeringAgent> = emptyList(),
) {
    private val agents = ArrayList<SteeringAgent>()

    init {
        addAll(initialAgents)
    }

    val tick: Long
        get() = system.tick

    fun add(agent: SteeringAgent) {
        require(agents.none { it.id == agent.id }) { "duplicate agent id: ${agent.id}" }
        agents.add(agent)
        agents.sortWith(AgentOrder)
    }

    fun addAll(newAgents: List<SteeringAgent>) {
        // Validate the whole batch first: a duplicate in the middle must not leave a partial add.
        val ids = HashSet<Long>(agents.size + newAgents.size)
        agents.forEach { ids.add(it.id) }
        for (agent in newAgents) {
            require(ids.add(agent.id)) { "duplicate agent id: ${agent.id}" }
        }
        agents.addAll(newAgents)
        agents.sortWith(AgentOrder)
    }

    fun remove(id: Long): Boolean {
        val index = agents.indexOfFirst { it.id == id }
        if (index < 0) return false
        agents.removeAt(index)
        return true
    }

    fun clear() {
        agents.clear()
    }

    fun agents(): List<SteeringAgent> = agents.toList()

    fun step(
        deltaTicks: Int,
        forceProvider: (SteeringAgent, List<SteeringAgent>) -> SteeringVec2,
    ): List<SteeringAgent> {
        val next = system.step(agents, deltaTicks, forceProvider)
        agents.clear()
        agents.addAll(next)
        return agents.toList()
    }

    fun snapshot(): SteeringSnapshot = SteeringSnapshot(system.tick, agents.toList())

    private companion object {
        val AgentOrder: Comparator<SteeringAgent> = compareBy { it.id }
    }
}

/**
 * Stable diagnostic view of a world/system state. Agent order is ascending id.
 * [toText] is stable across runs for identical state.
 */
data class SteeringSnapshot(
    val tick: Long,
    val agents: List<SteeringAgent>,
) {
    init {
        require(tick >= 0L) { "tick must be >= 0: $tick" }
        for (i in 1 until agents.size) {
            require(agents[i - 1].id < agents[i].id) {
                "snapshot agents must be ordered by strictly increasing id"
            }
        }
    }

    fun toText(): String {
        val text = StringBuilder()
        text.append("tick=").append(tick)
        text.append(" agents=").append(agents.size)
        for (agent in agents) {
            text.append('\n').append(agent)
        }
        return text.toString()
    }
}
