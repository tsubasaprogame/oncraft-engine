package org.oncraft.physics

internal object CircleCollision {
    fun circleCircle(first: PhysicsBody, second: PhysicsBody): CollisionContact? {
        val firstCircle = first.shape as Circle
        val secondCircle = second.shape as Circle
        val firstCenter = DVec2(first.x.toDouble(), first.y.toDouble())
        val secondCenter = DVec2(second.x.toDouble(), second.y.toDouble())
        val delta = secondCenter - firstCenter
        val radiusSum = firstCircle.radius.toDouble() + secondCircle.radius.toDouble()
        val distanceSquared = delta.lengthSquared()
        if (distanceSquared > radiusSum * radiusSum) return null

        val normal = delta.normalizedOr(DVec2(1.0, 0.0))
        val distance = PhysicsMath.sqrt(distanceSquared)
        val firstWitness = firstCenter + normal * firstCircle.radius.toDouble()
        val secondWitness = secondCenter - normal * secondCircle.radius.toDouble()
        return CollisionContact(
            normal,
            listOf(
                ContactFeature(
                    ConvexGeometry.midpoint(firstWitness, secondWitness),
                    radiusSum - distance,
                ),
            ),
        )
    }

    fun circleConvex(circleBody: PhysicsBody, convexBody: PhysicsBody): CollisionContact? {
        val circle = circleBody.shape as Circle
        val radius = circle.radius.toDouble()
        val center = DVec2(circleBody.x.toDouble(), circleBody.y.toDouble())
        val hull = ConvexGeometry.hull(convexBody)

        var closestFace = 0
        var greatestSeparation = Double.NEGATIVE_INFINITY
        for (index in hull.vertices.indices) {
            val separation = (center - hull.vertices[index]).dot(hull.edgeNormal(index))
            if (separation > greatestSeparation) {
                greatestSeparation = separation
                closestFace = index
            }
        }

        var closestPoint = hull.vertices[0]
        var closestDistanceSquared = Double.POSITIVE_INFINITY
        for (index in hull.vertices.indices) {
            val candidate = closestOnSegment(center, hull.vertices[index], hull.vertices[(index + 1) % hull.vertices.size])
            val distanceSquared = (candidate - center).lengthSquared()
            if (distanceSquared < closestDistanceSquared) {
                closestDistanceSquared = distanceSquared
                closestPoint = candidate
            }
        }

        val centerInside = greatestSeparation <= 0.0
        if (!centerInside && closestDistanceSquared > radius * radius) return null

        val normal: DVec2
        val penetration: Double
        if (centerInside || closestDistanceSquared <= 0.0) {
            normal = -hull.edgeNormal(closestFace)
            penetration = radius - greatestSeparation
        } else {
            val distance = PhysicsMath.sqrt(closestDistanceSquared)
            normal = (closestPoint - center) * (1.0 / distance)
            penetration = radius - distance
        }

        val circleWitness = center + normal * radius
        val convexWitness = if (centerInside) hull.support(-normal) else closestPoint
        return CollisionContact(
            normal,
            listOf(ContactFeature(ConvexGeometry.midpoint(circleWitness, convexWitness), penetration)),
        )
    }

    private fun closestOnSegment(point: DVec2, first: DVec2, second: DVec2): DVec2 {
        val segment = second - first
        val lengthSquared = segment.lengthSquared()
        if (lengthSquared <= 0.0) return first
        val fraction = ((point - first).dot(segment) / lengthSquared).coerceIn(0.0, 1.0)
        return first + segment * fraction
    }
}
