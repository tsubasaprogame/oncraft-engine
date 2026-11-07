package org.oncraft.physics

sealed interface PhysicsShape

data class Circle(val radius: Float) : PhysicsShape {
    init {
        require(radius.isFinite() && radius > 0f) { "Circle radius must be finite and positive" }
    }
}

data class Box(val halfWidth: Float, val halfHeight: Float) : PhysicsShape {
    init {
        require(halfWidth.isFinite() && halfWidth > 0f) {
            "Box half-width must be finite and positive"
        }
        require(halfHeight.isFinite() && halfHeight > 0f) {
            "Box half-height must be finite and positive"
        }
    }
}

class Polygon(vertices: List<Vec2>) : PhysicsShape {
    val vertices: List<Vec2> = vertices.toList()

    init {
        require(this.vertices.size >= 3) { "Polygon must have at least three vertices" }
        require(PhysicsMath.isConvex(this.vertices)) { "Polygon must be strictly convex" }
    }
}

data class Aabb(
    val minX: Float,
    val minY: Float,
    val maxX: Float,
    val maxY: Float,
)
