package org.oncraft.physics

data class ContactManifold(
    val firstEntityId: String,
    val secondEntityId: String,
    val normal: Vec2,
    val points: List<ContactPoint>,
) {
    init {
        require(firstEntityId < secondEntityId) { "Contact entities must use canonical order" }
        require(points.isNotEmpty() && points.size <= 2) { "Contact manifold must have one or two points" }
    }
}
