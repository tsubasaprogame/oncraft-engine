package org.oncraft.physics

internal data class BodyContact(
    val first: PhysicsBody,
    val second: PhysicsBody,
    val manifold: ContactManifold,
)

internal interface SolvedContact {
    fun impact(stepIndex: Long): Impact
}

internal class ContactSolver {

    fun solveVelocity(contacts: List<BodyContact>): List<SolvedContact> {
        val constraints = contacts.map(::ContactConstraint)
        repeat(VELOCITY_ITERATIONS) {
            for (constraint in constraints) {
                constraint.solve()
            }
        }
        return constraints
    }

    fun correctPositions(contacts: List<BodyContact>) {
        for (contact in contacts) {
            val first = contact.first
            val second = contact.second
            val inverseMassSum = first.inverseMass + second.inverseMass
            if (inverseMassSum == 0f) continue
            val penetration = contact.manifold.points.maxOf { it.penetration }
            val magnitude = (penetration - PENETRATION_SLOP).coerceAtLeast(0f) *
                POSITION_CORRECTION_PERCENT / inverseMassSum
            val correctionX = contact.manifold.normal.x * magnitude
            val correctionY = contact.manifold.normal.y * magnitude
            first.setPosition(
                first.x - correctionX * first.inverseMass,
                first.y - correctionY * first.inverseMass,
            )
            second.setPosition(
                second.x + correctionX * second.inverseMass,
                second.y + correctionY * second.inverseMass,
            )
        }
    }

    private class ContactConstraint(private val contact: BodyContact) : SolvedContact {
        private val friction = PhysicsMath.sqrt(
            (contact.first.material.friction * contact.second.material.friction).toDouble(),
        ).toFloat()
        private val restitution = maxOf(contact.first.material.restitution, contact.second.material.restitution)
        private val tangent = Vec2(-contact.manifold.normal.y, contact.manifold.normal.x)
        private val points = contact.manifold.points.map {
            PointConstraint(it, contact.first, contact.second, contact.manifold.normal, restitution)
        }

        fun solve() {
            for (point in points) {
                point.solveNormal(contact.first, contact.second, contact.manifold.normal)
                point.solveTangent(contact.first, contact.second, tangent, friction)
            }
        }

        override fun impact(stepIndex: Long): Impact {
            var positionX = 0f
            var positionY = 0f
            var normalImpulse = 0f
            var tangentImpulse = 0f
            for (point in points) {
                positionX += point.contact.position.x
                positionY += point.contact.position.y
                normalImpulse += point.normalImpulse
                tangentImpulse += point.tangentImpulse
            }
            return Impact(
                stepIndex = stepIndex,
                firstEntityId = contact.manifold.firstEntityId,
                secondEntityId = contact.manifold.secondEntityId,
                position = Vec2(positionX / points.size, positionY / points.size),
                normal = contact.manifold.normal,
                normalImpulse = normalImpulse,
                tangentImpulse = tangentImpulse,
            )
        }
    }

    private class PointConstraint(
        val contact: ContactPoint,
        first: PhysicsBody,
        second: PhysicsBody,
        normal: Vec2,
        restitution: Float,
    ) {
        private val firstRadiusX = contact.position.x - first.x
        private val firstRadiusY = contact.position.y - first.y
        private val secondRadiusX = contact.position.x - second.x
        private val secondRadiusY = contact.position.y - second.y
        private val inverseNormalMass = inverseEffectiveMass(
            first,
            second,
            firstRadiusX,
            firstRadiusY,
            secondRadiusX,
            secondRadiusY,
            normal,
        )
        private val bounce: Float
        var normalImpulse = 0f
        var tangentImpulse = 0f

        init {
            val relativeVelocity = relativeVelocity(
                first,
                second,
                firstRadiusX,
                firstRadiusY,
                secondRadiusX,
                secondRadiusY,
            )
            val normalSpeed = relativeVelocity.x * normal.x + relativeVelocity.y * normal.y
            bounce = if (normalSpeed < 0f) -restitution * normalSpeed else 0f
        }

        fun solveNormal(first: PhysicsBody, second: PhysicsBody, normal: Vec2) {
            val relativeVelocity = relativeVelocity(
                first,
                second,
                firstRadiusX,
                firstRadiusY,
                secondRadiusX,
                secondRadiusY,
            )
            val speed = relativeVelocity.x * normal.x + relativeVelocity.y * normal.y
            val impulseDelta = -(speed - bounce) * inverseNormalMass
            val oldImpulse = normalImpulse
            normalImpulse = (oldImpulse + impulseDelta).coerceAtLeast(0f)
            applyImpulse(first, second, normal, normalImpulse - oldImpulse, contact.position)
        }

        fun solveTangent(first: PhysicsBody, second: PhysicsBody, tangent: Vec2, friction: Float) {
            val inverseTangentMass = inverseEffectiveMass(
                first,
                second,
                firstRadiusX,
                firstRadiusY,
                secondRadiusX,
                secondRadiusY,
                tangent,
            )
            val relativeVelocity = relativeVelocity(
                first,
                second,
                firstRadiusX,
                firstRadiusY,
                secondRadiusX,
                secondRadiusY,
            )
            val speed = relativeVelocity.x * tangent.x + relativeVelocity.y * tangent.y
            val impulseDelta = -speed * inverseTangentMass
            val maximum = friction * normalImpulse
            val oldImpulse = tangentImpulse
            tangentImpulse = (oldImpulse + impulseDelta).coerceIn(-maximum, maximum)
            applyImpulse(first, second, tangent, tangentImpulse - oldImpulse, contact.position)
        }
    }

    private companion object {
        const val VELOCITY_ITERATIONS = 8
        const val POSITION_CORRECTION_PERCENT = 0.8f
        const val PENETRATION_SLOP = 0.001f

        fun inverseEffectiveMass(
            first: PhysicsBody,
            second: PhysicsBody,
            firstRadiusX: Float,
            firstRadiusY: Float,
            secondRadiusX: Float,
            secondRadiusY: Float,
            direction: Vec2,
        ): Float {
            val firstCross = firstRadiusX * direction.y - firstRadiusY * direction.x
            val secondCross = secondRadiusX * direction.y - secondRadiusY * direction.x
            val mass = first.inverseMass + second.inverseMass +
                first.inverseInertia * firstCross * firstCross +
                second.inverseInertia * secondCross * secondCross
            return if (mass > 0f && mass.isFinite()) 1f / mass else 0f
        }

        fun relativeVelocity(
            first: PhysicsBody,
            second: PhysicsBody,
            firstRadiusX: Float,
            firstRadiusY: Float,
            secondRadiusX: Float,
            secondRadiusY: Float,
        ): Vec2 = Vec2(
            second.linearVelocity.x - second.angularVelocity * secondRadiusY -
                first.linearVelocity.x + first.angularVelocity * firstRadiusY,
            second.linearVelocity.y + second.angularVelocity * secondRadiusX -
                first.linearVelocity.y - first.angularVelocity * firstRadiusX,
        )

        fun applyImpulse(
            first: PhysicsBody,
            second: PhysicsBody,
            direction: Vec2,
            magnitude: Float,
            position: Vec2,
        ) {
            val impulse = Vec2(direction.x * magnitude, direction.y * magnitude)
            first.addImpulse(Vec2(-impulse.x, -impulse.y), position)
            second.addImpulse(impulse, position)
        }
    }
}
