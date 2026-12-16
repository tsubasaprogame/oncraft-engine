package org.oncraft.rpg.demo

import org.oncraft.physics.jolt.Vec3
import org.oncraft.render.api.RenderEntity
import org.oncraft.render.api.RenderRpgPhase

/** One fixed tick of RPG demo input. Axes and look deltas are clamped on receipt. */
data class RpgInput(
    val moveX: Float = 0f,
    val moveZ: Float = 0f,
    val jump: Boolean = false,
    val sprint: Boolean = false,
    val lookYawDelta: Float = 0f,
    val lookPitchDelta: Float = 0f,
    val attack: Boolean = false,
    val cast: Boolean = false,
    val interact: Boolean = false,
    val reset: Boolean = false,
) {
    fun clamped(): RpgInput = copy(
        moveX = moveX.coerceIn(-1f, 1f),
        moveZ = moveZ.coerceIn(-1f, 1f),
        lookYawDelta = lookYawDelta.coerceIn(-MAX_LOOK_DELTA, MAX_LOOK_DELTA),
        lookPitchDelta = lookPitchDelta.coerceIn(-MAX_LOOK_DELTA, MAX_LOOK_DELTA),
    )

    companion object {
        const val MAX_LOOK_DELTA: Float = 1_000f
    }
}

data class RpgCameraState(
    val eyePosition: Vec3,
    val yaw: Float,
    val pitch: Float,
    val fovRadians: Float,
) {
    /** Unit look direction. Yaw 0 looks along +Z; positive pitch looks up. */
    fun forward(): Vec3 {
        val cosPitch = kotlin.math.cos(pitch)
        return Vec3(
            kotlin.math.sin(yaw) * cosPitch,
            kotlin.math.sin(pitch),
            kotlin.math.cos(yaw) * cosPitch,
        )
    }
}

enum class RpgEnemyKind { RAIDER, CHAMPION }

data class RpgEnemyState(
    val id: String,
    val kind: RpgEnemyKind,
    val position: Vec3,
    val yaw: Float,
    val health: Int,
    val maxHealth: Int,
    val alive: Boolean,
    val alerted: Boolean,
    val hitFlashTicks: Int,
    val attackTicks: Int,
)

data class RpgSpellBoltState(
    val id: Long,
    val position: Vec3,
    val velocity: Vec3,
)

data class RpgBurstState(
    val id: Long,
    val position: Vec3,
    val ticksRemaining: Int,
    val maxTicks: Int,
)

data class RpgSnapshot(
    val tick: Long,
    val playerPosition: Vec3,
    val playerVelocity: Vec3,
    val camera: RpgCameraState,
    val onGround: Boolean,
    val phase: RenderRpgPhase,
    val health: Int,
    val maxHealth: Int,
    val magicka: Int,
    val maxMagicka: Int,
    val stamina: Int,
    val maxStamina: Int,
    val locationName: String,
    val questTitle: String,
    val questObjective: String,
    val questStep: Int,
    val questStepCount: Int,
    val objectivePosition: Vec3,
    val interactionPrompt: String?,
    val bannerTitle: String?,
    val bannerSubtitle: String?,
    val bannerTicksRemaining: Long,
    val viewmodelSwing: Double,
    val spellFlash: Double,
    val posternOpen: Boolean,
    val gateOpen: Boolean,
    val enemies: List<RpgEnemyState>,
    val spellBolts: List<RpgSpellBoltState>,
    val bursts: List<RpgBurstState>,
    val sceneEntities: List<RenderEntity>,
)
