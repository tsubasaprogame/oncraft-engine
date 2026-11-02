package org.oncraft.physics

internal data class DVec2(val x: Double, val y: Double) {
    operator fun plus(other: DVec2) = DVec2(x + other.x, y + other.y)
    operator fun minus(other: DVec2) = DVec2(x - other.x, y - other.y)
    operator fun times(scale: Double) = DVec2(x * scale, y * scale)
    operator fun unaryMinus() = DVec2(-x, -y)

    fun dot(other: DVec2): Double = x * other.x + y * other.y
    fun lengthSquared(): Double = x * x + y * y

    fun normalizedOr(fallback: DVec2): DVec2 {
        val lengthSquared = lengthSquared()
        if (lengthSquared <= 0.0 || !lengthSquared.isFinite()) return fallback
        val length = PhysicsMath.sqrt(lengthSquared)
        if (length <= 0.0 || !length.isFinite()) return fallback
        return this * (1.0 / length)
    }
}

internal data class ContactFeature(val position: DVec2, val penetration: Double)

internal data class CollisionContact(
    val normal: DVec2,
    val points: List<ContactFeature>,
)

internal class ConvexHull(val vertices: List<DVec2>) {
    fun edgeNormal(index: Int): DVec2 {
        val edge = vertices[(index + 1) % vertices.size] - vertices[index]
        return DVec2(edge.y, -edge.x).normalizedOr(DVec2(1.0, 0.0))
    }

    fun support(direction: DVec2): DVec2 {
        var result = vertices[0]
        var bestProjection = result.dot(direction)
        for (index in 1 until vertices.size) {
            val projection = vertices[index].dot(direction)
            if (projection > bestProjection) {
                result = vertices[index]
                bestProjection = projection
            }
        }
        return result
    }
}

internal object ConvexGeometry {
    fun hull(body: PhysicsBody): ConvexHull =
        hull(body.shape, body.x.toDouble(), body.y.toDouble(), body.angle)

    fun hull(shape: PhysicsShape, x: Double, y: Double, angle: Float): ConvexHull {
        val localVertices = when (shape) {
            is Box -> listOf(
                DVec2(-shape.halfWidth.toDouble(), -shape.halfHeight.toDouble()),
                DVec2(shape.halfWidth.toDouble(), -shape.halfHeight.toDouble()),
                DVec2(shape.halfWidth.toDouble(), shape.halfHeight.toDouble()),
                DVec2(-shape.halfWidth.toDouble(), shape.halfHeight.toDouble()),
            )
            is Polygon -> shape.vertices.map { DVec2(it.x.toDouble(), it.y.toDouble()) }
            is Circle -> throw IllegalArgumentException("Circles do not have convex polygon features")
        }
        val cosine = PhysicsMath.cosine(angle)
        val sine = PhysicsMath.sine(angle)
        val worldVertices = localVertices.map { vertex ->
            DVec2(
                x + vertex.x * cosine - vertex.y * sine,
                y + vertex.x * sine + vertex.y * cosine,
            )
        }
        return ConvexHull(if (signedArea(worldVertices) < 0.0) worldVertices.reversed() else worldVertices)
    }

    fun midpoint(first: DVec2, second: DVec2): DVec2 = (first + second) * 0.5

    private fun signedArea(vertices: List<DVec2>): Double {
        var twiceArea = 0.0
        for (index in vertices.indices) {
            val first = vertices[index]
            val second = vertices[(index + 1) % vertices.size]
            twiceArea += first.x * second.y - second.x * first.y
        }
        return twiceArea * 0.5
    }
}
