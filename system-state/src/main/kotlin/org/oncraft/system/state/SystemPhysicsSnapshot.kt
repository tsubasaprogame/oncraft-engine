package org.oncraft.system.state

import com.fasterxml.jackson.annotation.JsonProperty

data class SystemPhysicsSnapshot(
    @JsonProperty("dynamicBodies") val dynamicBodies: List<DynamicPhysicsBodySnapshot> = emptyList(),
    @JsonProperty("initialized") val initialized: Boolean = false,
    @JsonProperty("stepIndex") val stepIndex: Long = 0L,
)

data class DynamicPhysicsBodySnapshot(
    @JsonProperty("entityId") val entityId: String,
    @JsonProperty("x") val x: Float = 0f,
    @JsonProperty("y") val y: Float = 0f,
    @JsonProperty("angle") val angle: Float = 0f,
    @JsonProperty("velocityX") val velocityX: Float = 0f,
    @JsonProperty("velocityY") val velocityY: Float = 0f,
    @JsonProperty("angularVelocity") val angularVelocity: Float = 0f,
)
