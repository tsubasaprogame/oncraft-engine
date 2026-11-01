package org.oncraft.physics

object ConvexNarrowphase {
    fun collide(first: PhysicsBody, second: PhysicsBody): ContactManifold? {
        require(first.entityId != second.entityId) { "Contact entities must have distinct IDs" }
        val canonicalFirst = if (first.entityId < second.entityId) first else second
        val canonicalSecond = if (canonicalFirst === first) second else first
        val contact = when {
            canonicalFirst.shape is Circle && canonicalSecond.shape is Circle ->
                CircleCollision.circleCircle(canonicalFirst, canonicalSecond)
            canonicalFirst.shape is Circle ->
                CircleCollision.circleConvex(canonicalFirst, canonicalSecond)
            canonicalSecond.shape is Circle -> {
                val circleContact = CircleCollision.circleConvex(canonicalSecond, canonicalFirst)
                circleContact?.copy(normal = -circleContact.normal)
            }
            else -> SatCollision.collide(canonicalFirst, canonicalSecond)
        }
        return contact?.let { manifold(canonicalFirst, canonicalSecond, it) }
    }

    private fun manifold(
        first: PhysicsBody,
        second: PhysicsBody,
        contact: CollisionContact,
    ): ContactManifold? {
        val normal = contact.normal.normalizedOr(DVec2(1.0, 0.0))
        val normalX = normal.x.toFloat()
        val normalY = normal.y.toFloat()
        if (!normalX.isFinite() || !normalY.isFinite()) return null

        val points = contact.points.map { feature ->
            val positionX = feature.position.x.toFloat()
            val positionY = feature.position.y.toFloat()
            val penetration = feature.penetration.coerceAtLeast(0.0).toFloat()
            if (!positionX.isFinite() || !positionY.isFinite() || !penetration.isFinite()) return null
            ContactPoint(Vec2(positionX, positionY), penetration)
        }
        return ContactManifold(first.entityId, second.entityId, Vec2(normalX, normalY), points)
    }
}
