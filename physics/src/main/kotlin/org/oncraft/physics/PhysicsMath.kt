package org.oncraft.physics

internal object PhysicsMath {
    fun sqrt(value: Double): Double = StrictMath.sqrt(value)

    fun cosine(angle: Float): Double = StrictMath.cos(angle.toDouble())

    fun sine(angle: Float): Double = StrictMath.sin(angle.toDouble())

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

    fun massProperties(shape: PhysicsShape, density: Float): MassProperties =
        when (shape) {
            is Circle -> circleMassProperties(shape, density)
            is Box -> boxMassProperties(shape, density)
            is Polygon -> polygonMassProperties(shape, density)
        }

    data class MassProperties(val mass: Float, val inertia: Float)

    private fun circleMassProperties(circle: Circle, density: Float): MassProperties {
        val radius = circle.radius.toDouble()
        val mass = density.toDouble() * StrictMath.PI * radius * radius
        val inertia = 0.5 * mass * radius * radius
        return validatedMassProperties(mass, inertia)
    }

    private fun boxMassProperties(box: Box, density: Float): MassProperties {
        val halfWidth = box.halfWidth.toDouble()
        val halfHeight = box.halfHeight.toDouble()
        val mass = density.toDouble() * 4.0 * halfWidth * halfHeight
        val inertia = mass * (halfWidth * halfWidth + halfHeight * halfHeight) / 3.0
        return validatedMassProperties(mass, inertia)
    }

    private fun polygonMassProperties(polygon: Polygon, density: Float): MassProperties {
        var twiceArea = 0.0
        var inertiaAccumulator = 0.0
        for (index in polygon.vertices.indices) {
            val first = polygon.vertices[index]
            val second = polygon.vertices[(index + 1) % polygon.vertices.size]
            val firstX = first.x.toDouble()
            val firstY = first.y.toDouble()
            val secondX = second.x.toDouble()
            val secondY = second.y.toDouble()
            val cross = firstX * secondY - secondX * firstY
            twiceArea += cross
            inertiaAccumulator += cross * (
                firstX * firstX + firstX * secondX + secondX * secondX +
                    firstY * firstY + firstY * secondY + secondY * secondY
                )
        }
        val mass = density.toDouble() * StrictMath.abs(twiceArea) * 0.5
        val inertia = density.toDouble() * StrictMath.abs(inertiaAccumulator) / 12.0
        return validatedMassProperties(mass, inertia)
    }

    private fun validatedMassProperties(mass: Double, inertia: Double): MassProperties {
        val floatMass = mass.toFloat()
        val floatInertia = inertia.toFloat()
        require(floatMass.isFinite() && floatMass > 0f) {
            "Dynamic body mass must be finite and positive"
        }
        require(floatInertia.isFinite() && floatInertia > 0f) {
            "Dynamic body inertia must be finite and positive"
        }
        return MassProperties(floatMass, floatInertia)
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
