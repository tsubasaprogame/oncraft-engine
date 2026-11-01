package org.oncraft.physics

internal object ReferenceClipper {
    fun clipToReferenceEdge(incident: List<DVec2>, referenceFirst: DVec2, referenceSecond: DVec2): List<DVec2> {
        val tangent = (referenceSecond - referenceFirst).normalizedOr(DVec2(1.0, 0.0))
        val firstClip = clip(incident, referenceFirst, -tangent)
        if (firstClip.isEmpty()) return emptyList()
        return clip(firstClip, referenceSecond, tangent)
    }

    private fun clip(points: List<DVec2>, planePoint: DVec2, planeNormal: DVec2): List<DVec2> {
        val result = mutableListOf<DVec2>()
        if (points.isEmpty()) return result

        var previous = points.last()
        var previousDistance = (previous - planePoint).dot(planeNormal)
        for (current in points) {
            val currentDistance = (current - planePoint).dot(planeNormal)
            if ((previousDistance <= 0.0) != (currentDistance <= 0.0)) {
                val denominator = previousDistance - currentDistance
                if (denominator != 0.0) {
                    val fraction = previousDistance / denominator
                    result += previous + (current - previous) * fraction
                }
            }
            if (currentDistance <= 0.0) result += current
            previous = current
            previousDistance = currentDistance
        }
        return result
    }
}
