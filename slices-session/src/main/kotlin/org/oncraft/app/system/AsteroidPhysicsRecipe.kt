package org.oncraft.app.system

import org.oncraft.physics.BodyDef
import org.oncraft.physics.BodyType
import org.oncraft.physics.Box
import org.oncraft.physics.Circle
import org.oncraft.physics.PhysicsShape
import org.oncraft.physics.Polygon
import org.oncraft.physics.Transform
import org.oncraft.physics.Vec2
import org.oncraft.space.model.AsteroidField

data class PhysicsFragment(
    val definition: BodyDef,
    val linearVelocity: Vec2 = Vec2(0f, 0f),
    val angularVelocity: Float = 0f,
) {
    init {
        require(definition.type == BodyType.DYNAMIC) { "Fragment ${definition.entityId} must be dynamic" }
    }
}

data class PhysicsFragmentRecipe(
    val sourceEntityId: String,
    val fragments: List<PhysicsFragment> = emptyList(),
) {
    init {
        require(sourceEntityId.isNotBlank()) { "Fragment source ID must not be blank" }
        require(fragments.map { it.definition.entityId }.distinct().size == fragments.size) {
            "Fragment IDs must be unique"
        }
    }
}

object AsteroidPhysicsRecipe {
    fun bodiesFor(field: AsteroidField, explicitSpecs: List<BodyDef>? = null): List<BodyDef> {
        if (explicitSpecs != null) return explicitSpecs.sortedBy { it.entityId }
        val fieldRadius = field.radius.toFloat().coerceAtLeast(8f)
        return (0 until DEFAULT_ASTEROID_COUNT).map { index ->
            val hash = stableHash("${field.id}:$index")
            val column = index % 3
            val row = index / 3
            val jitterX = ((hash ushr 1 and 7) - 3) / 3f
            val jitterY = ((hash ushr 4 and 7) - 3) / 3f
            BodyDef(
                entityId = "asteroid:${field.id}:$index",
                shape = Circle(0.75f + (hash ushr 7 and 3) * 0.25f),
                type = BodyType.DYNAMIC,
                transform = Transform(
                    x = field.center.x + (column - 1) * fieldRadius * 0.4f + jitterX * fieldRadius * 0.02f,
                    y = field.center.y + (row * 2 - 1) * fieldRadius * 0.25f + jitterY * fieldRadius * 0.02f,
                    angle = ((hash ushr 10 and 15) - 7) * 0.03125f,
                ),
            )
        }
    }

    fun fragmentsFor(source: BodyDef): PhysicsFragmentRecipe {
        val radius = shapeRadius(source.shape)
        val fragments = (0 until DEFAULT_FRAGMENT_COUNT).map { index ->
            val hash = stableHash("${source.entityId}:fragment:$index")
            val speed = 0.75f + (hash ushr 3 and 3) * 0.25f
            val direction = when (index) {
                0 -> Vec2(-1f, -0.5f)
                1 -> Vec2(1f, -0.5f)
                else -> Vec2(0f, 1f)
            }
            PhysicsFragment(
                definition = BodyDef(
                    entityId = "${source.entityId}:fragment:$index",
                    shape = Circle(radius * 0.5f),
                    type = BodyType.DYNAMIC,
                    transform = Transform(
                        x = source.transform.x + (index - 1) * radius,
                        y = source.transform.y + if (index == 1) -radius * 0.5f else radius * 0.5f,
                        angle = source.transform.angle,
                    ),
                    material = source.material,
                    filter = source.filter,
                ),
                linearVelocity = Vec2(direction.x * speed, direction.y * speed),
                angularVelocity = (index - 1) * 0.25f,
            )
        }
        return PhysicsFragmentRecipe(source.entityId, fragments.sortedBy { it.definition.entityId })
    }

    private fun shapeRadius(shape: PhysicsShape): Float = when (shape) {
        is Circle -> shape.radius
        is Box -> kotlin.math.sqrt(
            (shape.halfWidth * shape.halfWidth + shape.halfHeight * shape.halfHeight).toDouble(),
        ).toFloat()
        is Polygon -> shape.vertices.maxOf { vertex ->
            kotlin.math.sqrt((vertex.x * vertex.x + vertex.y * vertex.y).toDouble()).toFloat()
        }
    }

    private fun stableHash(value: String): Int {
        var hash = 0x811c9dc5.toInt()
        for (character in value) {
            hash = (hash xor character.code) * 0x01000193
        }
        return hash
    }

    private const val DEFAULT_ASTEROID_COUNT = 6
    private const val DEFAULT_FRAGMENT_COUNT = 3
}
