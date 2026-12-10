package org.oncraft.fps

import org.oncraft.physics.jolt.BodyId
import org.oncraft.physics.jolt.CharacterId
import org.oncraft.physics.jolt.CollisionFilter3
import org.oncraft.physics.jolt.JoltBodyDef
import org.oncraft.physics.jolt.JoltBodyType
import org.oncraft.physics.jolt.JoltCharacterDef
import org.oncraft.physics.jolt.JoltPhysicsConfig
import org.oncraft.physics.jolt.JoltPhysicsWorld
import org.oncraft.physics.jolt.JoltShape
import org.oncraft.physics.jolt.PhysicsTransform3
import org.oncraft.physics.jolt.Quat
import org.oncraft.physics.jolt.Vec3
import java.util.ArrayDeque
import java.util.TreeMap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Deterministic single-player FPS arena on top of Jolt.
 *
 * The world owns the physics world, the player's `CharacterVirtual`, static
 * arena geometry and hitscan targets. It advances exactly one fixed tick per
 * [step] call; no wall clock, RNG or thread is used.
 */
class FpsWorld(
    val playerConfig: FpsPlayerConfig = FpsPlayerConfig(),
    val weaponConfig: FpsWeaponConfig = FpsWeaponConfig(),
) : AutoCloseable {
    private val physics = JoltPhysicsWorld(
        JoltPhysicsConfig(gravity = playerConfig.gravity),
    )
    private val arenaParts = ArrayList<FpsArenaPart>()
    private val targets = TreeMap<String, MutableTarget>()
    private val targetsByBody = HashMap<BodyId, String>()
    private val shots = ArrayDeque<FpsShot>()
    private val playerCharacter: CharacterId

    private var tick: Long = 0L
    private var yaw: Float = 0f
    private var pitch: Float = 0f
    private var crouching: Boolean = false
    private var health: Int = playerConfig.maxHealth
    private var ammo: Int = weaponConfig.magazineSize
    private var cooldownTicks: Int = 0
    private var reloadTicksRemaining: Int = 0
    private var shotsFired: Long = 0L
    private var playerState: FpsPlayerState
    private var pendingInput: FpsInput = FpsInput()

    init {
        buildArena()
        buildTargets()
        playerCharacter = physics.createCharacter(
            JoltCharacterDef(
                shape = JoltShape.Capsule(playerConfig.radius, playerConfig.halfHeight),
                transform = PhysicsTransform3(playerStart()),
                maxSlopeAngleDegrees = 45f,
                groundLayerMask = 1 shl 0,
            ),
        )
        playerState = readPlayerState(physics.characterState(playerCharacter))
    }

    /** Advances exactly one fixed simulation tick. */
    fun step() {
        val input = pendingInput.clamped()
        pendingInput = FpsInput()
        if (input.reset) {
            reset()
            return
        }

        tick++
        yaw = normalizeAngle(
            yaw + input.lookYawDelta * playerConfig.mouseSensitivity,
        )
        pitch = (pitch + input.lookPitchDelta * playerConfig.mouseSensitivity)
            .coerceIn(-playerConfig.maxPitchRadians, playerConfig.maxPitchRadians)

        val before = physics.characterState(playerCharacter)
        val onGround = before.supported
        crouching = input.crouch && onGround
        var velocity = before.linearVelocity
        if (onGround && velocity.y < 0f) {
            velocity = Vec3(velocity.x, 0f, velocity.z)
        }

        val wish = wishDirection(input)
        val speed = when {
            crouching -> playerConfig.crouchSpeed
            input.sprint && input.moveZ > 0f -> playerConfig.sprintSpeed
            else -> playerConfig.walkSpeed
        }
        val targetHorizontal = Vec3(wish.x * speed, 0f, wish.z * speed)
        val horizontal = Vec3(velocity.x, 0f, velocity.z)
        val accelerated = if (wish.lengthSquared() < 1e-8f) {
            if (onGround) {
                moveTowards(horizontal, Vec3.ZERO, playerConfig.groundFriction * FIXED_STEP)
            } else {
                horizontal
            }
        } else {
            moveTowards(
                horizontal,
                targetHorizontal,
                (if (onGround) playerConfig.groundAcceleration else playerConfig.airAcceleration) *
                    FIXED_STEP,
            )
        }
        velocity = Vec3(accelerated.x, velocity.y, accelerated.z)

        val jumping = input.jump && onGround
        if (jumping) {
            velocity = Vec3(velocity.x, playerConfig.jumpSpeed, velocity.z)
        }
        physics.setCharacterLinearVelocity(playerCharacter, velocity)
        if (!onGround || jumping) {
            physics.applyCharacterGravity(playerCharacter, FIXED_STEP)
        }
        physics.moveCharacter(playerCharacter, FIXED_STEP)
        physics.stepFixed()

        val after = physics.characterState(playerCharacter)
        playerState = readPlayerState(after)

        updateWeapon(input)
        expireShots()
    }

    fun setInput(input: FpsInput) {
        pendingInput = input.clamped()
    }

    /** Returns the current immutable snapshot; targets and shots are sorted/stable. */
    fun snapshot(): FpsSnapshot {
        val camera = cameraState()
        return FpsSnapshot(
            tick = tick,
            player = playerState,
            camera = camera,
            weapon = FpsWeaponState(
                ammo = ammo,
                magazineSize = weaponConfig.magazineSize,
                cooldownTicks = cooldownTicks,
                reloadTicksRemaining = reloadTicksRemaining,
                shotsFired = shotsFired,
            ),
            targets = targets.values.map { it.snapshot() },
            shots = shots.toList(),
            arena = arenaParts.toList(),
        )
    }

    fun camera(): FpsCameraState = cameraState()

    fun reset() {
        physics.teleportCharacter(
            playerCharacter,
            PhysicsTransform3(playerStart(), Quat.IDENTITY),
        )
        yaw = 0f
        pitch = 0f
        crouching = false
        health = playerConfig.maxHealth
        ammo = weaponConfig.magazineSize
        cooldownTicks = 0
        reloadTicksRemaining = 0
        shotsFired = 0L
        shots.clear()
        targets.values.forEach { it.health = it.maxHealth }
        playerState = readPlayerState(physics.characterState(playerCharacter))
        pendingInput = FpsInput()
    }

    override fun close() {
        physics.close()
    }

    private fun updateWeapon(input: FpsInput) {
        if (reloadTicksRemaining > 0) {
            reloadTicksRemaining--
            if (reloadTicksRemaining == 0) {
                ammo = weaponConfig.magazineSize
            }
        }
        if (cooldownTicks > 0) {
            cooldownTicks--
        }
        if (
            input.reload &&
            reloadTicksRemaining == 0 &&
            ammo < weaponConfig.magazineSize
        ) {
            reloadTicksRemaining = weaponConfig.reloadTicks
        }
        if (reloadTicksRemaining > 0) {
            return
        }
        if (!input.fire || cooldownTicks > 0) {
            return
        }
        if (ammo <= 0) {
            if (weaponConfig.reloadTicks > 0) {
                reloadTicksRemaining = weaponConfig.reloadTicks
            }
            return
        }

        val camera = cameraState()
        val origin = camera.eyePosition
        val direction = camera.forward()
        val hit = physics.raycast(
            origin = origin,
            direction = direction,
            maxDistance = weaponConfig.rangeMeters,
            layerMask = CollisionFilter3.ALL_LAYERS,
        )
        val end = hit?.point ?: (origin + direction * weaponConfig.rangeMeters)
        val targetId = hit?.body?.let { targetsByBody[it] }
        val target = targetId?.let { targets[it] }
        if (target != null && target.health > 0) {
            target.health = (target.health - weaponConfig.damage).coerceAtLeast(0)
        }
        shots.addLast(
            FpsShot(
                tick = tick,
                from = origin,
                to = end,
                hitBody = hit?.body,
                hitTargetId = targetId,
                damage = if (target != null) weaponConfig.damage else 0,
            ),
        )
        ammo--
        cooldownTicks = weaponConfig.fireIntervalTicks
        shotsFired++
    }

    private fun expireShots() {
        while (shots.isNotEmpty() && tick - shots.first().tick > SHOT_LIFETIME_TICKS) {
            shots.removeFirst()
        }
    }

    private fun cameraState(): FpsCameraState {
        val crouchOffset = if (crouching) CROUCH_EYE_DROP else 0f
        val eye = Vec3(
            playerState.position.x,
            playerState.position.y + playerConfig.eyeOffset - crouchOffset,
            playerState.position.z,
        )
        return FpsCameraState(
            eyePosition = eye,
            yaw = yaw,
            pitch = pitch,
            fovRadians = playerConfig.fovRadians,
        )
    }

    private fun readPlayerState(state: org.oncraft.physics.jolt.JoltCharacterState): FpsPlayerState =
        FpsPlayerState(
            position = state.transform.position,
            velocity = state.linearVelocity,
            yaw = yaw,
            pitch = pitch,
            onGround = state.supported,
            crouching = crouching,
            health = health,
            maxHealth = playerConfig.maxHealth,
        )

    private fun playerStart(): Vec3 = Vec3(0f, playerConfig.centerHeight, PLAYER_START_Z)

    private fun wishDirection(input: FpsInput): Vec3 {
        val forward = Vec3(sin(yaw), 0f, cos(yaw))
        val right = Vec3(cos(yaw), 0f, -sin(yaw))
        val wish = forward * input.moveZ + right * input.moveX
        val lengthSquared = wish.x * wish.x + wish.z * wish.z
        if (lengthSquared <= 1e-8f) return Vec3.ZERO
        if (lengthSquared <= 1f) return wish
        val length = sqrt(lengthSquared)
        return Vec3(wish.x / length, 0f, wish.z / length)
    }

    private fun buildArena() {
        addBox(
            id = "floor",
            kind = FpsPartKind.FLOOR,
            position = Vec3(0f, -0.5f, 0f),
            halfExtents = Vec3(ARENA_HALF, 0.5f, ARENA_HALF),
        )
        addBox(
            id = "wall-north",
            kind = FpsPartKind.WALL,
            position = Vec3(0f, WALL_HEIGHT / 2f, -ARENA_HALF),
            halfExtents = Vec3(ARENA_HALF, WALL_HEIGHT / 2f, WALL_THICKNESS),
        )
        addBox(
            id = "wall-south",
            kind = FpsPartKind.WALL,
            position = Vec3(0f, WALL_HEIGHT / 2f, ARENA_HALF),
            halfExtents = Vec3(ARENA_HALF, WALL_HEIGHT / 2f, WALL_THICKNESS),
        )
        addBox(
            id = "wall-west",
            kind = FpsPartKind.WALL,
            position = Vec3(-ARENA_HALF, WALL_HEIGHT / 2f, 0f),
            halfExtents = Vec3(WALL_THICKNESS, WALL_HEIGHT / 2f, ARENA_HALF),
        )
        addBox(
            id = "wall-east",
            kind = FpsPartKind.WALL,
            position = Vec3(ARENA_HALF, WALL_HEIGHT / 2f, 0f),
            halfExtents = Vec3(WALL_THICKNESS, WALL_HEIGHT / 2f, ARENA_HALF),
        )
        addBox("crate-a", FpsPartKind.CRATE, Vec3(-6f, 1f, -8f), Vec3(1f, 1f, 1f))
        addBox("crate-b", FpsPartKind.CRATE, Vec3(6f, 1f, -8f), Vec3(1f, 1f, 1f))
        addBox("crate-c", FpsPartKind.CRATE, Vec3(0f, 1f, 2f), Vec3(1.5f, 1f, 1.5f))
        addBox("crate-d", FpsPartKind.CRATE, Vec3(-11f, 1f, 8f), Vec3(1f, 1f, 1f))
        addBox("crate-e", FpsPartKind.CRATE, Vec3(11f, 1f, 8f), Vec3(1f, 1f, 1f))
    }

    private fun buildTargets() {
        TARGET_POSITIONS.forEachIndexed { index, position ->
            val id = "target-${index + 1}"
            val body = physics.createBody(
                JoltBodyDef(
                    shape = JoltShape.Capsule(TARGET_RADIUS, TARGET_HALF_HEIGHT),
                    type = JoltBodyType.STATIC,
                    transform = PhysicsTransform3(position),
                ),
            )
            targets[id] = MutableTarget(
                id = id,
                body = body,
                position = position,
                health = TARGET_HEALTH,
                maxHealth = TARGET_HEALTH,
            )
            targetsByBody[body] = id
        }
    }

    private fun addBox(
        id: String,
        kind: FpsPartKind,
        position: Vec3,
        halfExtents: Vec3,
    ) {
        physics.createBody(
            JoltBodyDef(
                shape = JoltShape.Box(halfExtents),
                type = JoltBodyType.STATIC,
                transform = PhysicsTransform3(position),
            ),
        )
        arenaParts += FpsArenaPart(
            id = id,
            kind = kind,
            shape = FpsPartShape.BOX,
            position = position,
            halfExtents = halfExtents,
        )
    }

    private class MutableTarget(
        val id: String,
        val body: BodyId,
        val position: Vec3,
        var health: Int,
        val maxHealth: Int,
    ) {
        fun snapshot(): FpsTarget = FpsTarget(
            id = id,
            body = body,
            position = position,
            radius = TARGET_RADIUS,
            halfHeight = TARGET_HALF_HEIGHT,
            health = health,
            maxHealth = maxHealth,
        )
    }

    companion object {
        const val FIXED_STEP: Float = 1f / 60f
        const val ARENA_HALF: Float = 30f
        const val WALL_HEIGHT: Float = 4f
        const val WALL_THICKNESS: Float = 0.5f
        const val PLAYER_START_Z: Float = -22f
        const val TARGET_RADIUS: Float = 0.4f
        const val TARGET_HALF_HEIGHT: Float = 0.8f
        const val TARGET_HEALTH: Int = 100
        const val CROUCH_EYE_DROP: Float = 0.35f
        const val SHOT_LIFETIME_TICKS: Long = 12L

        private val TARGET_POSITIONS = listOf(
            Vec3(0f, 1.2f, -10f),
            Vec3(-8f, 1.2f, -4f),
            Vec3(8f, 1.2f, -4f),
            Vec3(-14f, 1.2f, 6f),
            Vec3(14f, 1.2f, 6f),
            Vec3(0f, 1.2f, 12f),
        )

        private fun moveTowards(current: Vec3, target: Vec3, maxDelta: Float): Vec3 {
            val dx = target.x - current.x
            val dy = target.y - current.y
            val dz = target.z - current.z
            val distance = sqrt(dx * dx + dy * dy + dz * dz)
            if (distance <= maxDelta || distance < 1e-8f) return target
            val scale = maxDelta / distance
            return Vec3(current.x + dx * scale, current.y + dy * scale, current.z + dz * scale)
        }

        private fun normalizeAngle(angle: Float): Float {
            var value = angle % (2f * PI.toFloat())
            if (value >= PI.toFloat()) value -= 2f * PI.toFloat()
            if (value < -PI.toFloat()) value += 2f * PI.toFloat()
            return value
        }
    }
}
