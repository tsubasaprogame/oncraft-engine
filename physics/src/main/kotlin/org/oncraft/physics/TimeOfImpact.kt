package org.oncraft.physics

internal data class CcdPose(val x: Double, val y: Double, val angle: Float)

internal class CcdTrajectory(
    val body: PhysicsBody,
    var startX: Double,
    var startY: Double,
    var targetX: Double,
    var targetY: Double,
    var startTime: Double = 0.0,
) {
    val angle: Float = body.angle

    fun poseAt(time: Double): CcdPose {
        val fraction = if (startTime >= 1.0) 1.0 else (time - startTime) / (1.0 - startTime)
        return CcdPose(
            startX + (targetX - startX) * fraction,
            startY + (targetY - startY) * fraction,
            angle,
        )
    }

    fun sweptAabb(fromTime: Double): Aabb {
        val current = poseAt(fromTime)
        return SweptAabb.of(
            PhysicsMath.worldAabb(body.shape, current.x.toFloat(), current.y.toFloat(), angle),
            PhysicsMath.worldAabb(body.shape, targetX.toFloat(), targetY.toFloat(), angle),
        )
    }
}

internal data class DistanceWitness(
    val distance: Double,
    val normal: DVec2,
    val position: DVec2,
)

internal data class ToiHit(
    val first: CcdTrajectory,
    val second: CcdTrajectory,
    val time: Double,
    val witness: DistanceWitness,
) {
    val pairKey: String = pairKey(first.body.entityId, second.body.entityId)

    private companion object {
        fun pairKey(first: String, second: String): String = "$first\u0000$second"
    }
}

internal object TimeOfImpact {
    fun between(first: CcdTrajectory, second: CcdTrajectory, fromTime: Double): ToiHit? {
        val firstDuration = (1.0 - first.startTime).coerceAtLeast(0.0)
        val secondDuration = (1.0 - second.startTime).coerceAtLeast(0.0)
        val firstDeltaX = if (firstDuration > 0.0) (first.targetX - first.startX) / firstDuration else 0.0
        val firstDeltaY = if (firstDuration > 0.0) (first.targetY - first.startY) / firstDuration else 0.0
        val secondDeltaX = if (secondDuration > 0.0) (second.targetX - second.startX) / secondDuration else 0.0
        val secondDeltaY = if (secondDuration > 0.0) (second.targetY - second.startY) / secondDuration else 0.0
        val relativeX = firstDeltaX - secondDeltaX
        val relativeY = firstDeltaY - secondDeltaY
        val relativeSpeed = PhysicsMath.sqrt(relativeX * relativeX + relativeY * relativeY)
        if (relativeSpeed <= MOTION_TOLERANCE || !relativeSpeed.isFinite()) return null

        var time = fromTime
        var lastWitness: DistanceWitness? = null
        repeat(MAX_ADVANCEMENT_ITERATIONS) {
            val witness = distance(first, second, time)
            lastWitness = witness
            val relative = DVec2(relativeX, relativeY)
            val closingSpeed = relative.dot(witness.normal)
            if (witness.distance <= CONTACT_TOLERANCE) {
                return if (closingSpeed > MOTION_TOLERANCE) ToiHit(first, second, time, witness) else null
            }
            if (closingSpeed <= 0.0) return null

            val advancement = witness.distance / relativeSpeed
            if (advancement <= TIME_TOLERANCE) return ToiHit(first, second, time, witness)
            time += advancement
            if (time > 1.0) return null
        }
        return ToiHit(first, second, time.coerceAtMost(1.0), lastWitness!!)
    }

    private fun distance(first: CcdTrajectory, second: CcdTrajectory, time: Double): DistanceWitness {
        val firstPose = first.poseAt(time)
        val secondPose = second.poseAt(time)
        val firstShape = first.body.shape
        val secondShape = second.body.shape
        return when {
            firstShape is Circle && secondShape is Circle -> circleCircle(firstPose, firstShape, secondPose, secondShape)
            firstShape is Circle -> circleHull(firstPose, firstShape, hull(second.body, secondPose))
            secondShape is Circle -> circleHull(secondPose, secondShape, hull(first.body, firstPose)).reversed()
            else -> hullHull(hull(first.body, firstPose), hull(second.body, secondPose))
        }
    }

    private fun circleCircle(
        firstPose: CcdPose,
        first: Circle,
        secondPose: CcdPose,
        second: Circle,
    ): DistanceWitness {
        val firstCenter = DVec2(firstPose.x, firstPose.y)
        val secondCenter = DVec2(secondPose.x, secondPose.y)
        val delta = secondCenter - firstCenter
        val centerDistance = PhysicsMath.sqrt(delta.lengthSquared())
        val normal = delta.normalizedOr(DVec2(1.0, 0.0))
        val firstWitness = firstCenter + normal * first.radius.toDouble()
        val secondWitness = secondCenter - normal * second.radius.toDouble()
        return DistanceWitness(
            (centerDistance - first.radius.toDouble() - second.radius.toDouble()).coerceAtLeast(0.0),
            normal,
            ConvexGeometry.midpoint(firstWitness, secondWitness),
        )
    }

    private fun circleHull(pose: CcdPose, circle: Circle, hull: ConvexHull): DistanceWitness {
        val center = DVec2(pose.x, pose.y)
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

        val radius = circle.radius.toDouble()
        if (greatestSeparation <= 0.0 || closestDistanceSquared <= radius * radius) {
            val normal = if (greatestSeparation <= 0.0) {
                -hull.edgeNormal(closestFace)
            } else {
                (closestPoint - center).normalizedOr(DVec2(1.0, 0.0))
            }
            val circleWitness = center + normal * radius
            return DistanceWitness(0.0, normal, ConvexGeometry.midpoint(circleWitness, closestPoint))
        }

        val centerDistance = PhysicsMath.sqrt(closestDistanceSquared)
        val normal = (closestPoint - center) * (1.0 / centerDistance)
        val circleWitness = center + normal * radius
        return DistanceWitness(
            centerDistance - radius,
            normal,
            ConvexGeometry.midpoint(circleWitness, closestPoint),
        )
    }

    private fun hullHull(first: ConvexHull, second: ConvexHull): DistanceWitness {
        val firstAxis = greatestSeparation(first, second)
        val secondAxis = greatestSeparation(second, first)
        if (firstAxis.separation <= 0.0 && secondAxis.separation <= 0.0) {
            val normal = if (firstAxis.separation >= secondAxis.separation) firstAxis.normal else -secondAxis.normal
            return DistanceWitness(
                0.0,
                normal,
                ConvexGeometry.midpoint(first.support(normal), second.support(-normal)),
            )
        }

        var bestDistanceSquared = Double.POSITIVE_INFINITY
        var bestFirst = first.vertices[0]
        var bestSecond = second.vertices[0]
        for (index in first.vertices.indices) {
            val vertex = first.vertices[index]
            for (edge in second.vertices.indices) {
                val point = closestOnSegment(vertex, second.vertices[edge], second.vertices[(edge + 1) % second.vertices.size])
                val distanceSquared = (point - vertex).lengthSquared()
                if (distanceSquared < bestDistanceSquared) {
                    bestDistanceSquared = distanceSquared
                    bestFirst = vertex
                    bestSecond = point
                }
            }
        }
        for (index in second.vertices.indices) {
            val vertex = second.vertices[index]
            for (edge in first.vertices.indices) {
                val point = closestOnSegment(vertex, first.vertices[edge], first.vertices[(edge + 1) % first.vertices.size])
                val distanceSquared = (point - vertex).lengthSquared()
                if (distanceSquared < bestDistanceSquared) {
                    bestDistanceSquared = distanceSquared
                    bestFirst = point
                    bestSecond = vertex
                }
            }
        }
        val delta = bestSecond - bestFirst
        val distance = PhysicsMath.sqrt(bestDistanceSquared)
        return DistanceWitness(
            distance,
            delta.normalizedOr(if (firstAxis.separation >= secondAxis.separation) firstAxis.normal else -secondAxis.normal),
            ConvexGeometry.midpoint(bestFirst, bestSecond),
        )
    }

    private fun greatestSeparation(reference: ConvexHull, other: ConvexHull): SeparationAxis {
        var separation = Double.NEGATIVE_INFINITY
        var normal = DVec2(1.0, 0.0)
        for (index in reference.vertices.indices) {
            val edgeNormal = reference.edgeNormal(index)
            var minimum = Double.POSITIVE_INFINITY
            for (vertex in other.vertices) {
                minimum = minOf(minimum, (vertex - reference.vertices[index]).dot(edgeNormal))
            }
            if (minimum > separation) {
                separation = minimum
                normal = edgeNormal
            }
        }
        return SeparationAxis(separation, normal)
    }

    private fun closestOnSegment(point: DVec2, first: DVec2, second: DVec2): DVec2 {
        val segment = second - first
        val lengthSquared = segment.lengthSquared()
        if (lengthSquared <= 0.0) return first
        val fraction = ((point - first).dot(segment) / lengthSquared).coerceIn(0.0, 1.0)
        return first + segment * fraction
    }

    private fun hull(body: PhysicsBody, pose: CcdPose): ConvexHull =
        ConvexGeometry.hull(body.shape, pose.x, pose.y, pose.angle)

    private fun DistanceWitness.reversed(): DistanceWitness = copy(normal = -normal)

    private data class SeparationAxis(val separation: Double, val normal: DVec2)

    private const val CONTACT_TOLERANCE = 1.0e-7
    private const val MOTION_TOLERANCE = 1.0e-5
    private const val TIME_TOLERANCE = 1.0e-12
    private const val MAX_ADVANCEMENT_ITERATIONS = 32
}

internal fun contactPairKey(first: String, second: String): String = "$first\u0000$second"
