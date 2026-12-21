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

    /**
     * A static terrain height field on a regular square grid.
     *
     * [heights] is stored row-major with `sampleCount` samples per row: the height at grid
     * coordinate `(xIndex, zIndex)` is `heights[zIndex * sampleCount + xIndex]`. A sample maps
     * to the local point `offset + scale * (xIndex, height, zIndex)`, so a grid that should sit
     * centred at the origin uses an [offset] of `(-halfExtent, 0, -halfExtent)`.
     */
    class HeightField(
        val sampleCount: Int,
        val heights: FloatArray,
        val scale: Vec3 = Vec3(1f, 1f, 1f),
        val offset: Vec3 = Vec3.ZERO,
        val bitsPerSample: Int = 16,
    ) : JoltShape {
        init {
            require(sampleCount >= 4) {
                "Height field sample count must be at least 4, got $sampleCount"
            }
            require(heights.size == sampleCount * sampleCount) {
                "Height field has ${heights.size} samples, expected ${sampleCount * sampleCount}"
            }
            require(scale.x > 0f && scale.y > 0f && scale.z > 0f) {
                "Height field scale must be positive on every axis"
            }
            require(bitsPerSample in 1..16) {
                "Height field bits per sample must be in 1..16, got $bitsPerSample"
            }
            require(heights.all { it.isFinite() }) {
                "Height field samples must be finite"
            }
        }

        /** Height at a grid sample, in local units after [scale] and [offset] are applied. */
        fun heightAt(xIndex: Int, zIndex: Int): Float {
            require(xIndex in 0 until sampleCount && zIndex in 0 until sampleCount) {
                "Height field sample index out of range: ($xIndex, $zIndex)"
            }
            return offset.y + scale.y * heights[zIndex * sampleCount + xIndex]
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is HeightField) return false
            return sampleCount == other.sampleCount &&
                heights.contentEquals(other.heights) &&
                scale == other.scale &&
                offset == other.offset &&
                bitsPerSample == other.bitsPerSample
        }

        override fun hashCode(): Int {
            var result = sampleCount
            result = 31 * result + heights.contentHashCode()
            result = 31 * result + scale.hashCode()
            result = 31 * result + offset.hashCode()
            result = 31 * result + bitsPerSample
            return result
        }

        override fun toString(): String =
            "HeightField(sampleCount=$sampleCount, scale=$scale, offset=$offset, bitsPerSample=$bitsPerSample)"
    }

    /**
     * A static triangle mesh built from indexed world-space positions.
     *
     * [vertices] stores `x, y, z` floats per vertex; [indices] stores three vertex indices per
     * triangle. Triangles are intended for static bodies (ground, ramps, road ribbons). The mesh
     * collides from both sides, so winding only matters for consumers that inspect the shape.
     */
    class TriangleMesh(
        val vertices: FloatArray,
        val indices: IntArray,
    ) : JoltShape {
        init {
            require(vertices.size >= 9 && vertices.size % 3 == 0) {
                "Triangle mesh vertices must contain at least one xyz triple"
            }
            require(vertices.all { it.isFinite() }) {
                "Triangle mesh vertices must be finite"
            }
            require(indices.size >= 3 && indices.size % 3 == 0) {
                "Triangle mesh indices must contain at least one triangle"
            }
            val vertexCount = vertices.size / 3
            require(indices.all { it in 0 until vertexCount }) {
                "Triangle mesh index out of range for $vertexCount vertices"
            }
        }

        val vertexCount: Int
            get() = vertices.size / 3

        val triangleCount: Int
            get() = indices.size / 3

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is TriangleMesh) return false
            return vertices.contentEquals(other.vertices) && indices.contentEquals(other.indices)
        }

        override fun hashCode(): Int {
            var result = vertices.contentHashCode()
            result = 31 * result + indices.contentHashCode()
            return result
        }

        override fun toString(): String =
            "TriangleMesh(vertices=$vertexCount, triangles=$triangleCount)"
    }
}
