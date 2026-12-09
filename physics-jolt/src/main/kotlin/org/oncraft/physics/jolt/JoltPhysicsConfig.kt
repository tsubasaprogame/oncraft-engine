package org.oncraft.physics.jolt

/** World configuration. The simulation is advanced only by explicit [JoltPhysicsWorld.step] calls. */
data class JoltPhysicsConfig(
    val gravity: Vec3 = Vec3(0f, -9.81f, 0f),
    val fixedStepSeconds: Float = 1f / 60f,
    val maxSubSteps: Int = 8,
    val maxBodies: Int = 1024,
    val maxBodyPairs: Int = 8192,
    val maxContactConstraints: Int = 4096,
    val maxCollisionFilterSlots: Int = 32,
    val allowSleeping: Boolean = true,
) {
    init {
        require(fixedStepSeconds.isFinite() && fixedStepSeconds > 0f) {
            "Fixed step must be finite and positive"
        }
        require(maxSubSteps >= 1) { "maxSubSteps must be at least 1" }
        require(maxBodies >= 1) { "maxBodies must be at least 1" }
        require(maxBodyPairs >= 1) { "maxBodyPairs must be at least 1" }
        require(maxContactConstraints >= 1) { "maxContactConstraints must be at least 1" }
        require(maxCollisionFilterSlots in 1..32) {
            "maxCollisionFilterSlots must be in 1..32"
        }
    }
}
