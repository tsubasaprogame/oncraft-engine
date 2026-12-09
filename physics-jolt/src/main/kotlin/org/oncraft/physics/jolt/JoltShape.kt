package org.oncraft.physics.jolt

/**
 * Collision shape for the Jolt backend. Shapes are value descriptions; the world creates and
 * owns the corresponding native objects.
 */
sealed interface JoltShape {
    data class Box(val halfExtents: Vec3) : JoltShape {
        init {
            require(halfExtents.x > 0f && halfExtents.y > 0f && halfExtents.z > 0f) {
                "Box half-extents must be positive"
            }
        }
    }

    data class Sphere(val radius: Float) : JoltShape {
        init {
            require(radius.isFinite() && radius > 0f) { "Sphere radius must be finite and positive" }
        }
    }

    /**
     * A capsule aligned with the local Y axis.
     *
     * @param radius radius of the hemispherical caps
     * @param halfHeight half-height of the cylindrical section (without the caps)
     */
    data class Capsule(val radius: Float, val halfHeight: Float) : JoltShape {
        init {
            require(radius.isFinite() && radius > 0f) { "Capsule radius must be finite and positive" }
            require(halfHeight.isFinite() && halfHeight >= 0f) {
                "Capsule half-height must be finite and non-negative"
            }
        }
    }

    /**
     * An infinite plane defined by `dot(normal, point) = constant`.
     *
     * The default is the horizontal ground plane `y = 0`.
     */
    data class Plane(
        val normal: Vec3 = Vec3.UNIT_Y,
        val constant: Float = 0f,
    ) : JoltShape {
        init {
            require(normal.lengthSquared() > 1e-12f) { "Plane normal must be non-zero" }
            require(constant.isFinite()) { "Plane constant must be finite" }
        }
    }

    /** A convex hull built from at least four non-coplanar points in local space. */
    data class ConvexHull(val points: List<Vec3>) : JoltShape {
        init {
            require(points.size >= 4) { "A convex hull needs at least four points" }
        }
    }
}
