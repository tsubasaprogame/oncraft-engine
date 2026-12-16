package org.oncraft.rpg.demo

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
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
import org.oncraft.render.api.RenderRpgPhase

/**
 * Deterministic original RPG vertical slice on top of Jolt.
 *
 * Route: Cinderwatch Keep (open the rusted postern) -> Thornvale road (ambush
 * by the Gloamfang raiders) -> the Spear Gate of Alderwatch. All gameplay
 * advances one fixed 1/60 s tick per [step] call; no wall clock or RNG is used.
 */
class RpgWorld : AutoCloseable {
    private val physics = JoltPhysicsWorld(JoltPhysicsConfig(gravity = GRAVITY))
    private val geometry = RpgSceneGeometry(physics)
    private val playerCharacter: CharacterId

    private val enemies = LinkedHashMap<String, MutableEnemy>()
    private val spellBolts = ArrayList<MutableBolt>()
    private val bursts = ArrayList<MutableBurst>()

    // Postern and gate colliders stay alive for the whole session. Opening moves
    // them below the world; reset restores them. This avoids destroying and
    // recreating Jolt bodies mid-session.
    private val doorBody: BodyId
    private val gateBody: BodyId

    private var tick: Long = 0L
    private var yaw: Float = 0f
    private var pitch: Float = 0f
    private var health: Int = MAX_HEALTH
    private var magicka: Float = MAX_MAGICKA.toFloat()
    private var stamina: Float = MAX_STAMINA.toFloat()
    private var staminaRegenDelay: Int = 0
    private var magickaRegenDelay: Int = 0
    private var sprintLocked: Boolean = false
    private var dead: Boolean = false

    private var swordCooldown: Int = 0
    private var spellCooldown: Int = 0
    private var swingTicksRemaining: Int = 0
    private var spellFlashTicks: Int = 0
    private var interactLatch: Boolean = false

    private var questStep: Int = 1
    private var posternOpen: Boolean = false
    private var gateOpen: Boolean = false
    private var ambushTriggered: Boolean = false
    private var ambushCleared: Boolean = false

    private var bannerTitle: String? = null
    private var bannerSubtitle: String? = null
    private var bannerTicksRemaining: Long = 0L
    private var interactionPrompt: String? = null
    private var nextEffectId: Long = 1L
    private var pendingInput: RpgInput = RpgInput()

    init {
        geometry.build()
        addWorldBounds()
        playerCharacter = physics.createCharacter(
            JoltCharacterDef(
                shape = JoltShape.Capsule(PLAYER_RADIUS, PLAYER_HALF_HEIGHT),
                transform = PhysicsTransform3(Vec3(RpgLayout.PLAYER_START_X, CENTER_HEIGHT, RpgLayout.PLAYER_START_Z)),
                maxSlopeAngleDegrees = 45f,
                groundLayerMask = 1 shl 0,
            ),
        )
        doorBody = createBarrierBody(
            halfExtents = Vec3(1.8f, 1.9f, 0.22f),
            center = Vec3(0f, 1.9f, RpgLayout.POSTERN_Z),
        )
        gateBody = createBarrierBody(
            halfExtents = Vec3(3.0f, 3.8f, 0.35f),
            center = Vec3(0f, 3.8f, RpgLayout.GATE_Z),
        )
        reset()
    }

    fun setInput(input: RpgInput) {
        pendingInput = input.clamped()
    }

    /** Advances exactly one fixed 1/60 s tick. */
    fun step() {
        val input = pendingInput.clamped()
        pendingInput = RpgInput()
        if (input.reset) {
            reset()
            return
        }
        tick++
        updateTimers()

        yaw = normalizeAngle(yaw + input.lookYawDelta * LOOK_SENSITIVITY)
        pitch = (pitch + input.lookPitchDelta * LOOK_SENSITIVITY)
            .coerceIn(-MAX_PITCH, MAX_PITCH)

        movePlayer(input)

        if (input.interact) {
            if (!interactLatch) {
                interactLatch = true
                tryInteract()
            }
        } else {
            interactLatch = false
        }

        if (!dead) {
            if (input.attack) trySwordAttack()
            if (input.cast) trySpellCast()
        }
        updateSpellBolts()
        updateEnemies()
        updateBursts()
        updateQuestProgress()
        regenerateVitals()
        interactionPrompt = computeInteractionPrompt()
    }

    fun reset() {
        physics.teleportCharacter(
            playerCharacter,
            PhysicsTransform3(Vec3(RpgLayout.PLAYER_START_X, CENTER_HEIGHT, RpgLayout.PLAYER_START_Z), Quat.IDENTITY),
        )
        physics.setCharacterLinearVelocity(playerCharacter, Vec3.ZERO)
        physics.setTransform(
            doorBody,
            PhysicsTransform3(Vec3(0f, 1.9f, RpgLayout.POSTERN_Z)),
        )
        physics.setTransform(
            gateBody,
            PhysicsTransform3(Vec3(0f, 3.8f, RpgLayout.GATE_Z)),
        )

        yaw = 0f
        pitch = 0f
        health = MAX_HEALTH
        magicka = MAX_MAGICKA.toFloat()
        stamina = MAX_STAMINA.toFloat()
        staminaRegenDelay = 0
        magickaRegenDelay = 0
        sprintLocked = false
        dead = false

        swordCooldown = 0
        spellCooldown = 0
        swingTicksRemaining = 0
        spellFlashTicks = 0
        interactLatch = false

        questStep = 1
        posternOpen = false
        gateOpen = false
        ambushTriggered = false
        ambushCleared = false

        bannerTitle = "Cinderwatch Keep"
        bannerSubtitle = "Escape through the rusted postern"
        bannerTicksRemaining = OPENING_BANNER_TICKS
        nextEffectId = 1L
        spellBolts.clear()
        bursts.clear()
        pendingInput = RpgInput()

        enemies.clear()
        createEnemies()
        interactionPrompt = computeInteractionPrompt()
    }

    fun snapshot(): RpgSnapshot {
        val player = physics.characterState(playerCharacter)
        val position = player.transform.position
        val camera = cameraState(position)
        val objective = objectivePosition(position)
        return RpgSnapshot(
            tick = tick,
            playerPosition = position,
            playerVelocity = player.linearVelocity,
            camera = camera,
            onGround = player.supported,
            phase = currentPhase(),
            health = health,
            maxHealth = MAX_HEALTH,
            magicka = floor(magicka).toInt().coerceIn(0, MAX_MAGICKA),
            maxMagicka = MAX_MAGICKA,
            stamina = floor(stamina).toInt().coerceIn(0, MAX_STAMINA),
            maxStamina = MAX_STAMINA,
            locationName = locationName(position),
            questTitle = QUEST_TITLE,
            questObjective = questObjective(),
            questStep = questStep,
            questStepCount = RpgLayout.QUEST_STEP_COUNT,
            objectivePosition = objective,
            interactionPrompt = interactionPrompt,
            bannerTitle = bannerTitle,
            bannerSubtitle = bannerSubtitle,
            bannerTicksRemaining = bannerTicksRemaining,
            viewmodelSwing = swingEnvelope(),
            spellFlash = if (spellFlashTicks > 0) spellFlashTicks.toDouble() / SPELL_FLASH_TICKS else 0.0,
            posternOpen = posternOpen,
            gateOpen = gateOpen,
            enemies = enemies.values.map { it.snapshot() },
            spellBolts = spellBolts.map { RpgSpellBoltState(it.id, it.position, it.velocity) },
            bursts = bursts.map { RpgBurstState(it.id, it.position, it.ticksRemaining, it.maxTicks) },
            sceneEntities = geometry.entities.toList(),
        )
    }

    fun camera(): RpgCameraState = cameraState(physics.characterState(playerCharacter).transform.position)

    fun playerPosition(): Vec3 = physics.characterState(playerCharacter).transform.position

    /** Test/debug helper: clear the current encounter by defeating every raider. */
    internal fun debugDefeatAllEnemies() {
        for (enemy in enemies.values) {
            if (enemy.alive) {
                enemy.health = 0
                enemy.alerted = true
            }
        }
    }

    /** Test/debug helper: open the postern without moving the player. */
    internal fun debugOpenPostern() {
        if (!posternOpen) openPostern()
    }

    /** Test/debug helper: move the player capsule without changing yaw or pitch. */
    internal fun debugTeleport(x: Float, z: Float) {
        physics.teleportCharacter(
            playerCharacter,
            PhysicsTransform3(Vec3(x, CENTER_HEIGHT, z), Quat.IDENTITY),
        )
        physics.setCharacterLinearVelocity(playerCharacter, Vec3.ZERO)
    }

    override fun close() {
        physics.close()
    }

    private fun addWorldBounds() {
        addStaticCollider(Vec3(-95f, 6f, 150f), Vec3(1f, 12f, 230f))
        addStaticCollider(Vec3(95f, 6f, 150f), Vec3(1f, 12f, 230f))
        addStaticCollider(Vec3(0f, 6f, -35f), Vec3(96f, 12f, 1f))
        addStaticCollider(Vec3(0f, 6f, 335f), Vec3(96f, 12f, 1f))
        // Close the curtain wall beyond the visible city ends so the player
        // cannot walk around the walled city through the open valley flanks.
        addStaticCollider(Vec3(-66f, 6f, RpgLayout.GATE_Z), Vec3(30f, 12f, 0.6f))
        addStaticCollider(Vec3(66f, 6f, RpgLayout.GATE_Z), Vec3(30f, 12f, 0.6f))
    }

    private fun addStaticCollider(center: Vec3, halfExtents: Vec3) {
        physics.createBody(
            JoltBodyDef(
                shape = JoltShape.Box(halfExtents),
                type = JoltBodyType.STATIC,
                transform = PhysicsTransform3(center),
            ),
        )
    }

    private fun createBarrierBody(halfExtents: Vec3, center: Vec3): BodyId =
        physics.createBody(
            JoltBodyDef(
                shape = JoltShape.Box(halfExtents),
                type = JoltBodyType.STATIC,
                transform = PhysicsTransform3(center),
            ),
        )

    private fun hideBarrier(body: BodyId) {
        physics.setTransform(body, PhysicsTransform3(HIDDEN_BARRIER))
    }

    private fun createEnemies() {
        fun addRaider(id: String, kind: RpgEnemyKind, x: Float, z: Float, maxHealth: Int, damage: Int, speed: Float) {
            enemies[id] = MutableEnemy(
                id = id,
                kind = kind,
                spawn = Vec3(x, 0f, z),
                initialYaw = PI.toFloat(),
                maxHealth = maxHealth,
                damage = damage,
                speed = speed,
            )
        }
        addRaider(
            "raider-1",
            RpgEnemyKind.RAIDER,
            RpgLayout.roadCenterX(74f) - 2.2f,
            74f,
            72,
            8,
            2.75f,
        )
        addRaider(
            "raider-2",
            RpgEnemyKind.RAIDER,
            RpgLayout.roadCenterX(82f) + 1.9f,
            82f,
            72,
            8,
            2.65f,
        )
        addRaider(
            "gloamfang-champion",
            RpgEnemyKind.CHAMPION,
            RpgLayout.roadCenterX(92f),
            92f,
            96,
            12,
            2.2f,
        )
    }

    private fun movePlayer(input: RpgInput) {
        val before = physics.characterState(playerCharacter)
        val onGround = before.supported
        var velocity = before.linearVelocity
        if (onGround && velocity.y < 0f) {
            velocity = Vec3(velocity.x, 0f, velocity.z)
        }
        val wish = if (dead) Vec3.ZERO else wishDirection(input)
        val sprinting = !dead &&
            input.sprint &&
            input.moveZ > 0.05f &&
            !sprintLocked &&
            onGround &&
            stamina > 0.5f &&
            wish.x * wish.x + wish.z * wish.z > 1e-4f
        val speed = if (sprinting) SPRINT_SPEED else WALK_SPEED
        if (sprinting) {
            stamina = (stamina - SPRINT_DRAIN_PER_TICK).coerceAtLeast(0f)
            staminaRegenDelay = 42
            if (stamina <= 0.5f) {
                sprintLocked = true
                stamina = 0f
            }
        }
        val targetHorizontal = Vec3(wish.x * speed, 0f, wish.z * speed)
        val horizontal = Vec3(velocity.x, 0f, velocity.z)
        val accelerated = if (wish.x * wish.x + wish.z * wish.z < 1e-8f) {
            if (onGround) moveTowards(horizontal, Vec3.ZERO, GROUND_FRICTION * FIXED_STEP) else horizontal
        } else {
            moveTowards(
                horizontal,
                targetHorizontal,
                (if (onGround) GROUND_ACCELERATION else AIR_ACCELERATION) * FIXED_STEP,
            )
        }
        velocity = Vec3(accelerated.x, velocity.y, accelerated.z)
        val jumping = !dead && input.jump && onGround
        if (jumping) {
            velocity = Vec3(velocity.x, JUMP_SPEED, velocity.z)
        }
        physics.setCharacterLinearVelocity(playerCharacter, velocity)
        if (!onGround || jumping) {
            physics.applyCharacterGravity(playerCharacter, FIXED_STEP)
        }
        physics.moveCharacter(playerCharacter, FIXED_STEP)
        physics.stepFixed()
    }

    private fun updateTimers() {
        if (bannerTicksRemaining > 0L) {
            bannerTicksRemaining--
            if (bannerTicksRemaining == 0L) {
                bannerTitle = null
                bannerSubtitle = null
            }
        }
        if (swordCooldown > 0) swordCooldown--
        if (spellCooldown > 0) spellCooldown--
        if (swingTicksRemaining > 0) swingTicksRemaining--
        if (spellFlashTicks > 0) spellFlashTicks--
    }

    private fun tryInteract() {
        if (dead) return
        val position = playerPosition()
        if (!posternOpen && nearPostern(position)) {
            openPostern()
        } else if (questStep == 4 && !gateOpen && nearGate(position)) {
            openGate()
        }
    }

    private fun openPostern() {
        posternOpen = true
        hideBarrier(doorBody)
        questStep = 2
        bannerTitle = "The Postern Yields"
        bannerSubtitle = "Thornvale lies beyond the wall"
        bannerTicksRemaining = 240
    }

    private fun openGate() {
        gateOpen = true
        hideBarrier(gateBody)
        questStep = 5
        bannerTitle = "Alderwatch"
        bannerSubtitle = "The Spear Gate opens before you"
        bannerTicksRemaining = 360
    }

    private fun nearPostern(position: Vec3): Boolean {
        if (position.z > RpgLayout.POSTERN_Z + 1.5f) return false
        return horizontalDistance(position, Vec3(0f, 0f, RpgLayout.POSTERN_INTERACT_Z)) < 3.2f
    }

    private fun nearGate(position: Vec3): Boolean {
        if (position.z > RpgLayout.GATE_Z + 1.5f) return false
        return horizontalDistance(position, Vec3(0f, 0f, RpgLayout.GATE_INTERACT_Z)) < 5.6f
    }

    private fun computeInteractionPrompt(): String? {
        if (dead) return null
        val position = playerPosition()
        if (!posternOpen && nearPostern(position)) return "Open the rusted postern"
        if (questStep == 4 && !gateOpen && nearGate(position)) return "Enter Alderwatch"
        return null
    }

    private fun trySwordAttack() {
        if (swordCooldown > 0 || stamina < SWORD_STAMINA_COST) return
        stamina = (stamina - SWORD_STAMINA_COST).coerceAtLeast(0f)
        staminaRegenDelay = 55
        swordCooldown = SWORD_COOLDOWN_TICKS
        swingTicksRemaining = SWING_TICKS

        val camera = camera()
        val eye = camera.eyePosition
        val forward = camera.forward()
        var best: MutableEnemy? = null
        var bestAlong = Float.MAX_VALUE
        for (enemy in enemies.values) {
            if (!enemy.alive) continue
            val center = Vec3(enemy.position.x, ENEMY_CENTER_Y, enemy.position.z)
            val vx = center.x - eye.x
            val vy = center.y - eye.y
            val vz = center.z - eye.z
            val along = vx * forward.x + vy * forward.y + vz * forward.z
            if (along < 0.15f || along > SWORD_RANGE) continue
            val distanceSquared = vx * vx + vy * vy + vz * vz
            val lateralSquared = distanceSquared - along * along
            if (lateralSquared > SWORD_ARC_RADIUS * SWORD_ARC_RADIUS) continue
            if (worldBlocked(eye, center, 0.8f)) continue
            if (along < bestAlong) {
                bestAlong = along
                best = enemy
            }
        }
        best?.let { damageEnemy(it, SWORD_DAMAGE) }
    }

    private fun trySpellCast() {
        if (spellCooldown > 0 || magicka < SPELL_COST) return
        magicka -= SPELL_COST
        magickaRegenDelay = 100
        spellCooldown = SPELL_COOLDOWN_TICKS
        spellFlashTicks = SPELL_FLASH_TICKS
        val camera = camera()
        val eye = camera.eyePosition
        val forward = camera.forward()
        spellBolts += MutableBolt(
            id = nextEffectId++,
            position = Vec3(
                eye.x + forward.x * 0.75f,
                eye.y - 0.12f + forward.y * 0.75f,
                eye.z + forward.z * 0.75f,
            ),
            velocity = Vec3(
                forward.x * SPELL_SPEED,
                forward.y * SPELL_SPEED,
                forward.z * SPELL_SPEED,
            ),
            yaw = yaw,
            pitch = pitch,
        )
    }

    private fun updateSpellBolts() {
        val iterator = spellBolts.iterator()
        while (iterator.hasNext()) {
            val bolt = iterator.next()
            bolt.ticks++
            val old = bolt.position
            val dx = bolt.velocity.x * FIXED_STEP
            val dy = bolt.velocity.y * FIXED_STEP
            val dz = bolt.velocity.z * FIXED_STEP
            val length = sqrt(dx * dx + dy * dy + dz * dz)
            if (length < 1e-5f) {
                iterator.remove()
                continue
            }
            val dir = Vec3(dx / length, dy / length, dz / length)
            val next = Vec3(old.x + dx, old.y + dy, old.z + dz)

            var hitEnemy: MutableEnemy? = null
            var hitEnemyAlong = Float.MAX_VALUE
            for (enemy in enemies.values) {
                if (!enemy.alive) continue
                val center = Vec3(enemy.position.x, ENEMY_CENTER_Y, enemy.position.z)
                val t = closestSegmentT(old, next, center)
                val px = old.x + dx * t
                val py = old.y + dy * t
                val pz = old.z + dz * t
                val ex = px - center.x
                val ey = py - center.y
                val ez = pz - center.z
                val distance = sqrt(ex * ex + ey * ey + ez * ez)
                if (distance <= SPELL_HIT_RADIUS) {
                    val along = t * length
                    if (along < hitEnemyAlong) {
                        hitEnemyAlong = along
                        hitEnemy = enemy
                    }
                }
            }
            val worldHit = physics.raycast(
                origin = old,
                direction = dir,
                maxDistance = length,
                layerMask = CollisionFilter3.ALL_LAYERS,
            )
            val worldBlocks = worldHit != null &&
                (hitEnemy == null || worldHit.distance < hitEnemyAlong - 0.35f)

            if (hitEnemy != null && !worldBlocks) {
                damageEnemy(hitEnemy, SPELL_DAMAGE)
                iterator.remove()
                continue
            }
            if (worldHit != null && worldBlocks) {
                spawnBurst(
                    Vec3(
                        worldHit.point.x + worldHit.normal.x * 0.08f,
                        worldHit.point.y + worldHit.normal.y * 0.08f,
                        worldHit.point.z + worldHit.normal.z * 0.08f,
                    ),
                    SPELL_BURST_TICKS,
                )
                iterator.remove()
                continue
            }
            bolt.position = next
            if (bolt.ticks >= SPELL_LIFE_TICKS) {
                iterator.remove()
            }
        }
    }

    private fun updateEnemies() {
        val player = playerPosition()
        for (enemy in enemies.values) {
            if (!enemy.alive) continue
            if (enemy.hitFlashTicks > 0) enemy.hitFlashTicks--
            if (enemy.attackTicks > 0) enemy.attackTicks--
            if (enemy.cooldownTicks > 0) enemy.cooldownTicks--
            if (!enemy.alerted) continue

            val dx = player.x - enemy.position.x
            val dz = player.z - enemy.position.z
            val distance = sqrt(dx * dx + dz * dz)
            if (distance > 1e-4f) {
                enemy.yaw = atan2(dx, dz)
            }
            val attackRange = if (enemy.kind == RpgEnemyKind.CHAMPION) 2.25f else 1.9f
            if (!dead && distance <= attackRange && enemy.cooldownTicks <= 0) {
                enemy.cooldownTicks = if (enemy.kind == RpgEnemyKind.CHAMPION) 74 else 84
                enemy.attackTicks = 16
                damagePlayer(enemy.damage)
                continue
            }
            val spawnDx = enemy.position.x - enemy.spawn.x
            val spawnDz = enemy.position.z - enemy.spawn.z
            val distanceFromSpawn = sqrt(spawnDx * spawnDx + spawnDz * spawnDz)
            val canChase = distance < AGGRO_RADIUS &&
                distanceFromSpawn < LEASH_RADIUS &&
                !dead
            if (canChase) {
                if (distance > attackRange * 0.92f) {
                    val step = enemy.speed * FIXED_STEP
                    enemy.position = Vec3(
                        enemy.position.x + dx / distance * step,
                        0f,
                        enemy.position.z + dz / distance * step,
                    )
                }
            } else if (distanceFromSpawn > 0.2f) {
                val step = enemy.speed * 0.75f * FIXED_STEP
                enemy.position = Vec3(
                    enemy.position.x - spawnDx / distanceFromSpawn * step,
                    0f,
                    enemy.position.z - spawnDz / distanceFromSpawn * step,
                )
            }
        }
    }

    private fun updateBursts() {
        val iterator = bursts.iterator()
        while (iterator.hasNext()) {
            val burst = iterator.next()
            burst.ticksRemaining--
            if (burst.ticksRemaining <= 0) iterator.remove()
        }
    }

    private fun updateQuestProgress() {
        if (dead) return
        val position = playerPosition()
        if (questStep == 2 && position.z >= RpgLayout.AMBUSH_TRIGGER_Z) {
            if (!ambushTriggered) {
                ambushTriggered = true
                questStep = 3
                for (enemy in enemies.values) enemy.alerted = true
                bannerTitle = "Ambush on the King's Road"
                bannerSubtitle = "Gloamfang raiders block the way to Alderwatch"
                bannerTicksRemaining = 260
            }
        }
        if (questStep == 3 && enemies.values.none { it.alive }) {
            ambushCleared = true
            questStep = 4
            bannerTitle = "Road Cleared"
            bannerSubtitle = "The Spear Gate of Alderwatch lies ahead"
            bannerTicksRemaining = 260
        }
    }

    private fun regenerateVitals() {
        if (dead) return
        if (staminaRegenDelay > 0) {
            staminaRegenDelay--
        } else if (stamina < MAX_STAMINA) {
            stamina = min(MAX_STAMINA.toFloat(), stamina + STAMINA_REGEN_PER_TICK)
        }
        if (sprintLocked && stamina >= 18f) {
            sprintLocked = false
        }
        if (magickaRegenDelay > 0) {
            magickaRegenDelay--
        } else if (magicka < MAX_MAGICKA) {
            magicka = min(MAX_MAGICKA.toFloat(), magicka + MAGICKA_REGEN_PER_TICK)
        }
    }

    private fun damageEnemy(enemy: MutableEnemy, damage: Int) {
        if (!enemy.alive) return
        enemy.health = (enemy.health - damage).coerceAtLeast(0)
        enemy.hitFlashTicks = 10
        spawnBurst(Vec3(enemy.position.x, ENEMY_CENTER_Y, enemy.position.z), if (damage > 36) 12 else 9)
    }

    private fun damagePlayer(amount: Int) {
        if (dead) return
        health = (health - amount).coerceAtLeast(0)
        if (health == 0) {
            dead = true
            bannerTitle = "You Have Fallen"
            bannerSubtitle = "Press R to rise again at Cinderwatch"
            bannerTicksRemaining = 600
            interactionPrompt = null
        }
    }

    private fun spawnBurst(position: Vec3, duration: Int) {
        bursts += MutableBurst(id = nextEffectId++, position = position, ticksRemaining = duration, maxTicks = duration)
    }

    private fun worldBlocked(from: Vec3, to: Vec3, clearance: Float): Boolean {
        val dx = to.x - from.x
        val dy = to.y - from.y
        val dz = to.z - from.z
        val length = sqrt(dx * dx + dy * dy + dz * dz)
        if (length < 1e-4f) return false
        val hit = physics.raycast(
            origin = from,
            direction = Vec3(dx / length, dy / length, dz / length),
            maxDistance = length,
            layerMask = CollisionFilter3.ALL_LAYERS,
        )
        return hit != null && hit.distance < length - clearance
    }

    private fun closestSegmentT(from: Vec3, to: Vec3, point: Vec3): Float {
        val abx = to.x - from.x
        val aby = to.y - from.y
        val abz = to.z - from.z
        val denom = abx * abx + aby * aby + abz * abz
        if (denom < 1e-8f) return 0f
        val apx = point.x - from.x
        val apy = point.y - from.y
        val apz = point.z - from.z
        return ((apx * abx + apy * aby + apz * abz) / denom).coerceIn(0f, 1f)
    }

    private fun cameraState(position: Vec3): RpgCameraState = RpgCameraState(
        eyePosition = Vec3(position.x, position.y + EYE_OFFSET, position.z),
        yaw = yaw,
        pitch = pitch,
        fovRadians = FOV_RADIANS,
    )

    private fun wishDirection(input: RpgInput): Vec3 {
        val forward = Vec3(sin(yaw), 0f, cos(yaw))
        val right = Vec3(cos(yaw), 0f, -sin(yaw))
        val wx = forward.x * input.moveZ + right.x * input.moveX
        val wz = forward.z * input.moveZ + right.z * input.moveX
        val lengthSquared = wx * wx + wz * wz
        if (lengthSquared <= 1e-8f) return Vec3.ZERO
        if (lengthSquared <= 1f) return Vec3(wx, 0f, wz)
        val length = sqrt(lengthSquared)
        return Vec3(wx / length, 0f, wz / length)
    }

    private fun currentPhase(): RenderRpgPhase = when {
        dead -> RenderRpgPhase.DEFEATED
        questStep >= 5 -> RenderRpgPhase.COMPLETE
        questStep == 3 -> RenderRpgPhase.COMBAT
        else -> RenderRpgPhase.EXPLORING
    }

    private fun locationName(position: Vec3): String = when {
        gateOpen || questStep >= 5 || position.z > RpgLayout.GATE_Z + 1.2f -> "Alderwatch"
        position.z < 25.5f -> "Cinderwatch Keep"
        position.z < 56f -> "Cinderwatch Road"
        position.z < 238f -> "Thornvale"
        else -> "Alderwatch Gate"
    }

    private fun questObjective(): String = when (questStep) {
        1 -> "Open the rusted postern and escape Cinderwatch Keep"
        2 -> "Follow the King's Road into Thornvale"
        3 -> {
            val remaining = enemies.values.count { it.alive }
            "Defeat the Gloamfang raiders ($remaining remaining)"
        }
        4 -> "Reach the Spear Gate of Alderwatch"
        else -> "Alderwatch welcomes you — the road is safe"
    }

    private fun objectivePosition(player: Vec3): Vec3 = when (questStep) {
        1 -> Vec3(0f, 1.4f, RpgLayout.POSTERN_Z)
        2 -> Vec3(RpgLayout.roadCenterX(56f), 1.4f, 56f)
        3 -> {
            val nearest = enemies.values
                .filter { it.alive }
                .minByOrNull { horizontalDistance(player, it.position) }
            nearest?.let { Vec3(it.position.x, ENEMY_CENTER_Y, it.position.z) }
                ?: Vec3(0f, 1.6f, RpgLayout.GATE_Z)
        }
        4 -> Vec3(0f, 1.6f, RpgLayout.GATE_Z)
        else -> Vec3(0f, 1.6f, RpgLayout.CITY_CENTER_Z)
    }

    private fun swingEnvelope(): Double {
        if (swingTicksRemaining <= 0) return 0.0
        val progress = 1f - swingTicksRemaining.toFloat() / SWING_TICKS
        return sin(progress.coerceIn(0f, 1f) * PI.toFloat()).toDouble()
    }

    private fun MutableEnemy.snapshot(): RpgEnemyState = RpgEnemyState(
        id = id,
        kind = kind,
        position = position,
        yaw = yaw,
        health = health,
        maxHealth = maxHealth,
        alive = alive,
        alerted = alerted,
        hitFlashTicks = hitFlashTicks,
        attackTicks = attackTicks,
    )

    private class MutableEnemy(
        val id: String,
        val kind: RpgEnemyKind,
        val spawn: Vec3,
        val initialYaw: Float,
        val maxHealth: Int,
        val damage: Int,
        val speed: Float,
    ) {
        var position: Vec3 = spawn
        var yaw: Float = initialYaw
        var health: Int = maxHealth
        var alerted: Boolean = false
        var hitFlashTicks: Int = 0
        var attackTicks: Int = 0
        var cooldownTicks: Int = 0
        val alive: Boolean get() = health > 0
    }

    private class MutableBolt(
        val id: Long,
        var position: Vec3,
        val velocity: Vec3,
        val yaw: Float,
        val pitch: Float,
    ) {
        var ticks: Int = 0
    }

    private class MutableBurst(
        val id: Long,
        val position: Vec3,
        var ticksRemaining: Int,
        val maxTicks: Int,
    )

    companion object {
        const val FIXED_STEP: Float = 1f / 60f
        const val MAX_HEALTH: Int = 100
        const val MAX_MAGICKA: Int = 60
        const val MAX_STAMINA: Int = 100
        const val PLAYER_RADIUS: Float = 0.35f
        const val PLAYER_HALF_HEIGHT: Float = 0.55f
        const val EYE_HEIGHT: Float = 1.62f
        const val CENTER_HEIGHT: Float = PLAYER_HALF_HEIGHT + PLAYER_RADIUS
        const val EYE_OFFSET: Float = EYE_HEIGHT - CENTER_HEIGHT
        const val WALK_SPEED: Float = 4.4f
        const val SPRINT_SPEED: Float = 6.8f
        const val GROUND_ACCELERATION: Float = 42f
        const val AIR_ACCELERATION: Float = 8f
        const val GROUND_FRICTION: Float = 32f
        const val JUMP_SPEED: Float = 5.3f
        const val MAX_PITCH: Float = 1.42f
        const val LOOK_SENSITIVITY: Float = 0.0025f
        val FOV_RADIANS: Float = Math.toRadians(72.0).toFloat()
        val GRAVITY: Vec3 = Vec3(0f, -18f, 0f)
        val HIDDEN_BARRIER: Vec3 = Vec3(0f, -80f, 0f)

        const val SWORD_DAMAGE: Int = 36
        const val SPELL_DAMAGE: Int = 42
        const val SWORD_STAMINA_COST: Float = 14f
        const val SPELL_COST: Float = 18f
        const val SWORD_COOLDOWN_TICKS: Int = 24
        const val SPELL_COOLDOWN_TICKS: Int = 24
        const val SWING_TICKS: Int = 16
        const val SPELL_FLASH_TICKS: Int = 12

        const val SWORD_RANGE: Float = 3.7f
        const val SWORD_ARC_RADIUS: Float = 1.1f
        const val SPELL_SPEED: Float = 36f
        const val SPELL_LIFE_TICKS: Int = 46
        const val SPELL_HIT_RADIUS: Float = 0.95f
        const val ENEMY_CENTER_Y: Float = 1.05f
        const val SPELL_BURST_TICKS: Int = 12

        const val SPRINT_DRAIN_PER_TICK: Float = 0.2f
        const val STAMINA_REGEN_PER_TICK: Float = 0.42f
        const val MAGICKA_REGEN_PER_TICK: Float = 0.22f
        const val AGGRO_RADIUS: Float = 50f
        const val LEASH_RADIUS: Float = 44f
        const val QUEST_TITLE: String = "The Road to Alderwatch"
        const val OPENING_BANNER_TICKS: Long = 300L

        private fun horizontalDistance(a: Vec3, b: Vec3): Float {
            val dx = a.x - b.x
            val dz = a.z - b.z
            return sqrt(dx * dx + dz * dz)
        }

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

        private fun degrees(radians: Float): Double = Math.toDegrees(radians.toDouble())

        private fun normalizeDegrees(value: Double): Double {
            var result = value % 360.0
            if (result > 180.0) result -= 360.0
            if (result < -180.0) result += 360.0
            return result
        }
    }
}
