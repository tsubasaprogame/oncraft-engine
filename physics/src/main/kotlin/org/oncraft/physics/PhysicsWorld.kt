package org.oncraft.physics

class PhysicsWorld(
    val config: PhysicsConfig = PhysicsConfig(),
) {
    private val bodiesById = sortedMapOf<String, PhysicsBody>()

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
        body.setPose(pose.x, pose.y, pose.angle)
    }

    fun step() {
        stepIndex++
    }
}
