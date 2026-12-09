package org.oncraft.physics.jolt

/** Result of trying to load the Jolt native runtime on this machine. */
data class JoltAvailability(
    val available: Boolean,
    val reason: String?,
    val platform: String,
    val version: String?,
)
