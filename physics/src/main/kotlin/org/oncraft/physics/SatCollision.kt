package org.oncraft.physics

internal object SatCollision {
    fun collide(first: PhysicsBody, second: PhysicsBody): CollisionContact? {
        val firstHull = ConvexGeometry.hull(first)
        val secondHull = ConvexGeometry.hull(second)
        val firstAxis = leastPenetratingAxis(firstHull, secondHull)
        val secondAxis = leastPenetratingAxis(secondHull, firstHull)
        if (firstAxis.separation > SEPARATION_EPSILON || secondAxis.separation > SEPARATION_EPSILON) return null

        val firstIsReference = firstAxis.separation + SEPARATION_EPSILON >= secondAxis.separation
        val reference = if (firstIsReference) firstHull else secondHull
        val incident = if (firstIsReference) secondHull else firstHull
        val referenceAxis = if (firstIsReference) firstAxis else secondAxis
        val referenceNormal = referenceAxis.normal
        val canonicalNormal = if (firstIsReference) referenceNormal else -referenceNormal
        val referenceFirst = reference.vertices[referenceAxis.edgeIndex]
        val referenceSecond = reference.vertices[(referenceAxis.edgeIndex + 1) % reference.vertices.size]
        val incidentEdge = incidentEdge(incident, referenceNormal)
        val clipped = ReferenceClipper.clipToReferenceEdge(
            listOf(incident.vertices[incidentEdge], incident.vertices[(incidentEdge + 1) % incident.vertices.size]),
            referenceFirst,
            referenceSecond,
        )

        val tangent = (referenceSecond - referenceFirst).normalizedOr(DVec2(1.0, 0.0))
        val features = clipped.mapNotNull { point ->
            val separation = (point - referenceFirst).dot(referenceNormal)
            if (separation > CLIPPING_EPSILON) {
                null
            } else {
                ContactFeature(point - referenceNormal * (separation * 0.5), -separation)
            }
        }.sortedWith(
            compareBy<ContactFeature> { it.position.dot(tangent) }
                .thenBy { it.position.x }
                .thenBy { it.position.y },
        )
        val distinct = distinctFeatures(features)
        if (distinct.isNotEmpty()) return CollisionContact(canonicalNormal, distinct)

        val firstWitness = firstHull.support(canonicalNormal)
        val secondWitness = secondHull.support(-canonicalNormal)
        val separation = if (firstIsReference) firstAxis.separation else secondAxis.separation
        return CollisionContact(
            canonicalNormal,
            listOf(ContactFeature(ConvexGeometry.midpoint(firstWitness, secondWitness), -separation)),
        )
    }

    private fun leastPenetratingAxis(reference: ConvexHull, other: ConvexHull): Axis {
        var bestSeparation = Double.NEGATIVE_INFINITY
        var bestEdge = 0
        var bestNormal = DVec2(1.0, 0.0)
        for (edgeIndex in reference.vertices.indices) {
            val normal = reference.edgeNormal(edgeIndex)
            var separation = Double.POSITIVE_INFINITY
            for (vertex in other.vertices) {
                separation = minOf(separation, (vertex - reference.vertices[edgeIndex]).dot(normal))
            }
            if (separation > bestSeparation) {
                bestSeparation = separation
                bestEdge = edgeIndex
                bestNormal = normal
            }
        }
        return Axis(bestSeparation, bestEdge, bestNormal)
    }

    private fun incidentEdge(incident: ConvexHull, referenceNormal: DVec2): Int {
        var bestEdge = 0
        var bestProjection = Double.POSITIVE_INFINITY
        for (index in incident.vertices.indices) {
            val projection = incident.edgeNormal(index).dot(referenceNormal)
            if (projection < bestProjection) {
                bestProjection = projection
                bestEdge = index
            }
        }
        return bestEdge
    }

    private fun distinctFeatures(sorted: List<ContactFeature>): List<ContactFeature> {
        val result = mutableListOf<ContactFeature>()
        for (feature in sorted) {
            if (result.none { (it.position - feature.position).lengthSquared() <= DUPLICATE_EPSILON }) {
                result += feature
            }
        }
        return if (result.size <= 2) result else listOf(result.first(), result.last())
    }

    private data class Axis(val separation: Double, val edgeIndex: Int, val normal: DVec2)

    private const val SEPARATION_EPSILON = 1.0e-6
    private const val CLIPPING_EPSILON = SEPARATION_EPSILON
    private const val DUPLICATE_EPSILON = 1.0e-18
}
