package org.oncraft.physics

internal object PhysicsMath {
    fun isConvex(vertices: List<Vec2>): Boolean {
        var winding = 0
        for (index in vertices.indices) {
            val a = vertices[index]
            val b = vertices[(index + 1) % vertices.size]
            val c = vertices[(index + 2) % vertices.size]
            val abX = (b.x - a.x).toDouble()
            val abY = (b.y - a.y).toDouble()
            val bcX = (c.x - b.x).toDouble()
            val bcY = (c.y - b.y).toDouble()
            val cross = abX * bcY - abY * bcX
            if (cross == 0.0) return false
            val currentWinding = if (cross > 0.0) 1 else -1
            if (winding != 0 && winding != currentWinding) return false
            winding = currentWinding
        }
        return true
    }

    fun cellCoordinate(value: Float, cellSize: Float): Int =
        StrictMath.floor(value.toDouble() / cellSize.toDouble()).toInt()

    fun worldAabb(shape: PhysicsShape, x: Float, y: Float, angle: Float): Aabb =
        when (shape) {
            is Circle -> Aabb(
                x - shape.radius,
                y - shape.radius,
                x + shape.radius,
                y + shape.radius,
            )
            is Box -> boxAabb(shape, x, y, angle)
            is Polygon -> polygonAabb(shape, x, y, angle)
        }

    private fun boxAabb(box: Box, x: Float, y: Float, angle: Float): Aabb {
        val cosine = StrictMath.cos(angle.toDouble()).toFloat()
        val sine = StrictMath.sin(angle.toDouble()).toFloat()
        val extentX = StrictMath.abs(cosine) * box.halfWidth +
            StrictMath.abs(sine) * box.halfHeight
        val extentY = StrictMath.abs(sine) * box.halfWidth +
            StrictMath.abs(cosine) * box.halfHeight
        return Aabb(x - extentX, y - extentY, x + extentX, y + extentY)
    }

    private fun polygonAabb(polygon: Polygon, x: Float, y: Float, angle: Float): Aabb {
        val cosine = StrictMath.cos(angle.toDouble()).toFloat()
        val sine = StrictMath.sin(angle.toDouble()).toFloat()
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        polygon.vertices.forEach { vertex ->
            val worldX = x + vertex.x * cosine - vertex.y * sine
            val worldY = y + vertex.x * sine + vertex.y * cosine
            minX = minOf(minX, worldX)
            minY = minOf(minY, worldY)
            maxX = maxOf(maxX, worldX)
            maxY = maxOf(maxY, worldY)
        }
        return Aabb(minX, minY, maxX, maxY)
    }
}
