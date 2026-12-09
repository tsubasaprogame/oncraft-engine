package org.oncraft.physics.jolt

/** Immutable race state produced by [RaceSimulation.snapshot]. */
data class RaceSnapshot(
    /** Number of completed fixed physics steps. */
    val tick: Long,
    val carTransform: PhysicsTransform3,
    val carVelocity: Vec3,
    /** Magnitude of the chassis linear velocity, in metres per second. */
    val speed: Float,
    /** Signed speed along the chassis forward axis; negative while reversing. */
    val forwardSpeed: Float,
    /** Checkpoint that must be passed next, or `null` when the track has none. */
    val nextCheckpoint: RaceCheckpoint?,
    val nextCheckpointIndex: Int,
    val checkpointCount: Int,
    /** Number of fully completed checkpoint cycles. */
    val lapsCompleted: Int,
    /** Fraction of the current lap's checkpoints already passed, in `0..1`. */
    val lapProgress: Float,
)
