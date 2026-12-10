package org.oncraft.physics.jolt

/**
 * Description of a Jolt `CharacterVirtual`.
 *
 * The character is a capsule aligned with the Y axis. It is not a rigid body:
 * it resolves collisions against the world during [JoltPhysicsWorld.moveCharacter]
 * and does not push dynamic bodies.
 */
data class JoltCharacterDef(
    val shape: JoltShape.Capsule = JoltShape.Capsule(radius = 0.35f, halfHeight = 0.55f),
    val transform: PhysicsTransform3 = PhysicsTransform3.IDENTITY,
    val filter: CollisionFilter3 = CollisionFilter3(),
    val maxSlopeAngleDegrees: Float = 45f,
    val mass: Float = 70f,
    val maxStrength: Float = 100f,
    val characterPadding: Float = 0.02f,
    /** Layer mask used by the downward ground probe. */
    val groundLayerMask: Int = CollisionFilter3.ALL_LAYERS,
) {
    init {
        require(maxSlopeAngleDegrees.isFinite() && maxSlopeAngleDegrees in 1f..89f) {
            "maxSlopeAngleDegrees must be in 1..89"
        }
        require(mass.isFinite() && mass > 0f) { "Character mass must be finite and positive" }
        require(maxStrength.isFinite() && maxStrength > 0f) {
            "Character maxStrength must be finite and positive"
        }
        require(characterPadding.isFinite() && characterPadding >= 0f) {
            "Character padding must be finite and non-negative"
        }
    }
}
