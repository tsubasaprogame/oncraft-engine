package org.oncraft.physics

class PhysicsWorld(
    val config: PhysicsConfig = PhysicsConfig(),
) {
    private val bodiesById = sortedMapOf<String, PhysicsBody>()
    private val broadphase = UniformHashGridBroadphase(cellSize = 2f)
    private val solver = ContactSolver()
    private val impacts = mutableListOf<Impact>()

    val bodies: List<PhysicsBody>
        get() = bodiesById.values.toList()

    var stepIndex: Long = 0L
        private set

    fun addBody(definition: BodyDef): PhysicsBody {
        require(!bodiesById.containsKey(definition.entityId)) {
            "Duplicate physics entity ID: ${definition.entityId}"
        }
        val body = PhysicsBody(definition)
        bodiesById[definition.entityId] = body
        return body
    }

    fun removeBody(entityId: String): PhysicsBody? = bodiesById.remove(entityId)

    fun body(entityId: String): PhysicsBody? = bodiesById[entityId]

    fun setKinematicPose(entityId: String, pose: Transform) {
        val body = requireNotNull(bodiesById[entityId]) { "Unknown physics entity ID: $entityId" }
        require(body.type == BodyType.KINEMATIC) { "Body $entityId is not kinematic" }
        val inverseDt = 1f / config.fixedDt
        val velocity = Vec2((pose.x - body.x) * inverseDt, (pose.y - body.y) * inverseDt)
        val angularVelocity = (pose.angle - body.angle) * inverseDt
        body.setPose(pose.x, pose.y, pose.angle)
        body.setKinematicVelocity(velocity, angularVelocity)
    }

    fun applyForce(entityId: String, force: Vec2, worldPoint: Vec2? = null) {
        requireBody(entityId).addForce(force, worldPoint)
    }

    fun applyImpulse(entityId: String, impulse: Vec2, worldPoint: Vec2? = null) {
        requireBody(entityId).addImpulse(impulse, worldPoint)
    }

    fun step() {
        stepIndex++
        for (body in bodiesById.values) {
            body.integrate(config.fixedDt)
        }

        val solved = solver.solveVelocity(findContacts())
        repeat(POSITION_ITERATIONS) {
            val contacts = findContacts()
            if (contacts.isEmpty()) return@repeat
            solver.correctPositions(contacts)
        }
        for (contact in solved) {
            impacts += contact.impact(stepIndex)
        }
        for (body in bodiesById.values) {
            body.clearForces()
        }
    }

    fun drainEvents(): List<Impact> {
        val result = impacts.toList()
        impacts.clear()
        return result
    }

    private fun findContacts(): List<BodyContact> {
        val bodies = bodiesById.values.toList()
        broadphase.rebuild(bodies)
        val contacts = mutableListOf<BodyContact>()
        for (index in 0 until broadphase.pairCount) {
            val first = bodiesById.getValue(broadphase.firstEntityId(index))
            val second = bodiesById.getValue(broadphase.secondEntityId(index))
            if (first.type != BodyType.DYNAMIC && second.type != BodyType.DYNAMIC) continue
            if (!first.filter.collidesWith(second.filter)) continue
            val manifold = ConvexNarrowphase.collide(first, second) ?: continue
            contacts += BodyContact(first, second, manifold)
        }
        return contacts
    }

    private fun requireBody(entityId: String): PhysicsBody =
        requireNotNull(bodiesById[entityId]) { "Unknown physics entity ID: $entityId" }

    private companion object {
        const val POSITION_ITERATIONS = 3
    }
}
