package org.oncraft.rpg.demo

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import org.oncraft.render.api.RenderCamera
import org.oncraft.render.api.RenderCameraMode
import org.oncraft.render.api.RenderColor
import org.oncraft.render.api.RenderEntity
import org.oncraft.render.api.RenderMeshKind
import org.oncraft.render.api.RenderRpgHud
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderVector3
import org.oncraft.render.api.RenderWorldPhase

/**
 * Maps the deterministic RPG world snapshot to schema-v1 render channels:
 * generic entities, a FIRST_PERSON camera and the optional `rpgHud` payload.
 */
object RpgSceneMapper {
    fun map(snapshot: RpgSnapshot, sequence: Long): RenderSnapshot {
        val entities = ArrayList<RenderEntity>(snapshot.sceneEntities.size + 48)
        entities.addAll(snapshot.sceneEntities)
        if (!snapshot.posternOpen) addClosedPostern(entities)
        addGate(entities, snapshot.gateOpen)
        snapshot.enemies.forEach { addEnemy(entities, it) }
        snapshot.spellBolts.forEach { bolt ->
            entities += sphere(
                id = "spell-bolt-${bolt.id}",
                position = bolt.position,
                scale = 0.42f,
                color = ARCANE_CORE,
                metallic = 0f,
                roughness = 0.3f,
                emissive = ARCANE_CORE,
                layer = "spell",
            )
            entities += sphere(
                id = "spell-halo-${bolt.id}",
                position = org.oncraft.physics.jolt.Vec3(
                    bolt.position.x - bolt.velocity.x * 0.015f,
                    bolt.position.y - bolt.velocity.y * 0.015f,
                    bolt.position.z - bolt.velocity.z * 0.015f,
                ),
                scale = 0.24f,
                color = ARCANE_GLOW,
                metallic = 0f,
                roughness = 0.4f,
                emissive = ARCANE_GLOW,
                layer = "spell",
            )
        }
        snapshot.bursts.forEach { burst ->
            val elapsed = (burst.maxTicks - burst.ticksRemaining).coerceAtLeast(0)
            val progress = (elapsed.toFloat() / burst.maxTicks.coerceAtLeast(1)).coerceIn(0f, 1f)
            val size = 0.28f + progress * 1.15f
            val color = if (progress < 0.45f) ARCANE_CORE else ARCANE_GLOW
            entities += sphere(
                id = "burst-${burst.id}",
                position = burst.position,
                scale = size,
                color = color,
                metallic = 0f,
                roughness = 0.35f,
                emissive = color,
                layer = "burst",
            )
        }
        entities.sortBy { it.id }

        val camera = RenderCamera(
            mode = RenderCameraMode.FIRST_PERSON,
            eyePosition = snapshot.camera.eyePosition.toRender(),
            yaw = snapshot.camera.yaw,
            pitch = snapshot.camera.pitch,
            fov = snapshot.camera.fovRadians,
        )
        val hud = buildHud(snapshot)
        return RenderSnapshot(
            sequence = sequence,
            tick = snapshot.tick,
            systemId = "rpg-demo",
            worldPhase = RenderWorldPhase.RESOLVING,
            ships = emptyList(),
            bodies = emptyList(),
            entities = entities,
            camera = camera,
            rpgHud = hud,
        )
    }

    private fun buildHud(snapshot: RpgSnapshot): RenderRpgHud {
        val heading = positiveDegrees(degrees(snapshot.camera.yaw))
        val dx = snapshot.objectivePosition.x - snapshot.playerPosition.x
        val dz = snapshot.objectivePosition.z - snapshot.playerPosition.z
        val objectiveDistance = sqrt(dx * dx + dz * dz)
        val worldBearing = degrees(atan2(dx, dz))
        val relative = normalizeDegrees(worldBearing - heading)
        val bannerActive = snapshot.bannerTicksRemaining > 0L
        return RenderRpgHud(
            phase = snapshot.phase,
            health = snapshot.health,
            maxHealth = snapshot.maxHealth,
            magicka = snapshot.magicka,
            maxMagicka = snapshot.maxMagicka,
            stamina = snapshot.stamina,
            maxStamina = snapshot.maxStamina,
            compassHeading = heading,
            objectiveBearing = relative,
            objectiveDistance = objectiveDistance.toDouble(),
            locationName = snapshot.locationName,
            questTitle = snapshot.questTitle,
            questObjective = snapshot.questObjective,
            questStep = snapshot.questStep,
            questStepCount = snapshot.questStepCount,
            interactionPrompt = snapshot.interactionPrompt,
            bannerTitle = if (bannerActive) snapshot.bannerTitle else null,
            bannerSubtitle = if (bannerActive) snapshot.bannerSubtitle else null,
            bannerTicksRemaining = snapshot.bannerTicksRemaining,
            viewmodelSwing = snapshot.viewmodelSwing,
            spellFlash = snapshot.spellFlash,
        )
    }

    private fun addClosedPostern(entities: MutableList<RenderEntity>) {
        val z = RpgLayout.POSTERN_Z
        entities += box(
            id = "postern-door",
            center = Triple(0f, 1.9f, z),
            scale = Triple(3.52f, 3.78f, 0.34f),
            color = OAK_DARK,
            roughness = 0.9f,
            layer = "door",
        )
        for ((index, y) in floatArrayOf(0.7f, 1.9f, 3.1f).withIndex()) {
            entities += box(
                id = "postern-band-$index",
                center = Triple(0f, y, z - 0.19f),
                scale = Triple(3.62f, 0.18f, 0.1f),
                color = IRON,
                metallic = 0.6f,
                roughness = 0.45f,
                layer = "door",
            )
        }
        entities += box(
            id = "postern-bar",
            center = Triple(0f, 1.9f, z - 0.2f),
            scale = Triple(0.24f, 3.55f, 0.12f),
            color = IRON_DARK,
            metallic = 0.5f,
            roughness = 0.5f,
            layer = "door",
        )
        entities += sphere(
            id = "postern-ring",
            position = org.oncraft.physics.jolt.Vec3(-0.62f, 1.55f, z - 0.27f),
            scale = 0.32f,
            color = IRON_DARK,
            metallic = 0.6f,
            roughness = 0.4f,
            emissive = null,
            layer = "door",
        )
    }

    private fun addGate(entities: MutableList<RenderEntity>, gateOpen: Boolean) {
        val z = RpgLayout.GATE_Z
        if (!gateOpen) {
            for (side in intArrayOf(-1, 1)) {
                val label = if (side < 0) "l" else "r"
                entities += box(
                    id = "gate-door-$label",
                    center = Triple(side * 1.49f, 3.75f, z),
                    scale = Triple(2.94f, 7.48f, 0.42f),
                    color = OAK_DARK,
                    roughness = 0.9f,
                    layer = "gate",
                )
            }
            for ((index, y) in floatArrayOf(1.1f, 2.9f, 4.7f, 6.4f).withIndex()) {
                entities += box(
                    id = "gate-band-$index",
                    center = Triple(0f, y, z - 0.24f),
                    scale = Triple(5.96f, 0.24f, 0.16f),
                    color = IRON,
                    metallic = 0.6f,
                    roughness = 0.45f,
                    layer = "gate",
                )
            }
            entities += box(
                id = "gate-seam",
                center = Triple(0f, 3.75f, z - 0.25f),
                scale = Triple(0.16f, 7.2f, 0.14f),
                color = IRON_DARK,
                metallic = 0.5f,
                roughness = 0.5f,
                layer = "gate",
            )
            entities += box(
                id = "gate-seal",
                center = Triple(0f, 4.35f, z - 0.29f),
                scale = Triple(1.9f, 1.9f, 0.14f),
                color = GOLD,
                rotationZ = 0.785f,
                metallic = 0.7f,
                roughness = 0.35f,
                emissive = GOLD,
                layer = "gate",
            )
            entities += box(
                id = "gate-seal-core",
                center = Triple(0f, 4.35f, z - 0.37f),
                scale = Triple(0.8f, 0.8f, 0.12f),
                color = CRIMSON,
                rotationZ = 0.785f,
                roughness = 0.5f,
                layer = "gate",
            )
        } else {
            for (side in intArrayOf(-1, 1)) {
                val label = if (side < 0) "l" else "r"
                entities += box(
                    id = "gate-open-$label",
                    center = Triple(side * 3.25f, 3.75f, z - 1.65f),
                    scale = Triple(2.95f, 7.48f, 0.38f),
                    color = OAK_DARK,
                    rotationY = side * 1.12f,
                    roughness = 0.9f,
                    layer = "gate",
                )
                entities += box(
                    id = "gate-open-band-$label",
                    center = Triple(side * 3.25f, 4.7f, z - 1.65f),
                    scale = Triple(3.05f, 0.24f, 0.44f),
                    color = IRON,
                    rotationY = side * 1.12f,
                    metallic = 0.6f,
                    roughness = 0.45f,
                    layer = "gate",
                )
            }
        }
    }

    private fun addEnemy(entities: MutableList<RenderEntity>, enemy: RpgEnemyState) {
        val scale = if (enemy.kind == RpgEnemyKind.CHAMPION) 1.16f else 1f
        if (!enemy.alive) {
            entities += box(
                id = "${enemy.id}-slain",
                center = Triple(enemy.position.x, 0.23f, enemy.position.z),
                scale = Triple(0.8f * scale, 0.42f, 1.55f * scale),
                color = GLOAM_SLAIN,
                rotationY = enemy.yaw,
                roughness = 0.9f,
                layer = "corpse",
            )
            return
        }
        val flashing = enemy.hitFlashTicks > 0
        val lunge = if (enemy.attackTicks > 0) {
            val phase = (enemy.attackTicks / 16f).coerceIn(0f, 1f)
            sin(phase * PI.toFloat()) * 0.32f
        } else {
            0f
        }
        val forwardX = sin(enemy.yaw)
        val forwardZ = cos(enemy.yaw)
        val x = enemy.position.x + forwardX * lunge
        val z = enemy.position.z + forwardZ * lunge
        val bodyColor = when {
            flashing -> RenderColor(0.96f, 0.76f, 0.5f)
            enemy.kind == RpgEnemyKind.CHAMPION -> GLOAM_CHAMPION
            else -> GLOAM_RAIDER
        }
        entities += capsule(
            id = "${enemy.id}-body",
            center = Triple(x, 1.05f * scale, z),
            scale = Triple(0.84f * scale, 2.05f * scale, 0.84f * scale),
            color = bodyColor,
            rotationY = enemy.yaw,
            roughness = 0.82f,
            emissive = if (flashing) RenderColor(0.35f, 0.22f, 0.08f) else null,
            layer = "enemy",
        )
        entities += sphereEntity(
            id = "${enemy.id}-hood",
            position = org.oncraft.physics.jolt.Vec3(x - forwardX * 0.06f, 2.22f * scale, z - forwardZ * 0.06f),
            scale = 0.64f * scale,
            color = if (flashing) bodyColor else GLOAM_HOOD,
            roughness = 0.9f,
            emissive = null,
            layer = "enemy",
        )
        entities += sphereEntity(
            id = "${enemy.id}-face",
            position = org.oncraft.physics.jolt.Vec3(x + forwardX * 0.2f, 2.18f * scale, z + forwardZ * 0.2f),
            scale = 0.34f * scale,
            color = GLOAM_FACE,
            roughness = 0.8f,
            emissive = if (enemy.kind == RpgEnemyKind.CHAMPION) GLOAM_EMBER else null,
            layer = "enemy",
        )
        val sideX = cos(enemy.yaw)
        val sideZ = -sin(enemy.yaw)
        val swing = if (enemy.attackTicks > 0) {
            sin((enemy.attackTicks / 16f).coerceIn(0f, 1f) * PI.toFloat()) * 0.8f
        } else {
            -0.25f
        }
        entities += box(
            id = "${enemy.id}-blade",
            center = Triple(
                x + sideX * 0.62f * scale + forwardX * (0.25f + swing),
                1.35f * scale + swing * 0.35f,
                z + sideZ * 0.62f * scale + forwardZ * (0.25f + swing),
            ),
            scale = Triple(0.12f, if (enemy.kind == RpgEnemyKind.CHAMPION) 1.55f else 1.25f, 0.3f),
            color = GLOAM_BLADE,
            rotationY = enemy.yaw,
            rotationZ = 0.55f + swing * 0.8f,
            metallic = 0.55f,
            roughness = 0.4f,
            layer = "enemy",
        )
        if (enemy.kind == RpgEnemyKind.CHAMPION) {
            for (side in intArrayOf(-1, 1)) {
                entities += box(
                    id = "${enemy.id}-pauldron-$side",
                    center = Triple(
                        x + sideX * side * 0.48f * scale,
                        1.86f * scale,
                        z + sideZ * side * 0.48f * scale,
                    ),
                    scale = Triple(0.52f, 0.28f, 0.56f),
                    color = GLOAM_EMBER,
                    rotationY = enemy.yaw,
                    metallic = 0.4f,
                    roughness = 0.5f,
                    emissive = GLOAM_EMBER,
                    layer = "enemy",
                )
            }
        }
    }

    private fun box(
        id: String,
        center: Triple<Float, Float, Float>,
        scale: Triple<Float, Float, Float>,
        color: RenderColor,
        rotationY: Float = 0f,
        rotationZ: Float = 0f,
        metallic: Float = 0f,
        roughness: Float = 0.8f,
        emissive: RenderColor? = null,
        layer: String? = null,
    ): RenderEntity = RenderEntity(
        id = id,
        mesh = RenderMeshKind.BOX,
        position = RenderVector3(center.first.toDouble(), center.second.toDouble(), center.third.toDouble()),
        rotation = RenderVector3(0.0, rotationY.toDouble(), rotationZ.toDouble()),
        scale = RenderVector3(scale.first.toDouble(), scale.second.toDouble(), scale.third.toDouble()),
        baseColor = color,
        metallic = metallic,
        roughness = roughness,
        emissive = emissive,
        layer = layer,
    )

    private fun capsule(
        id: String,
        center: Triple<Float, Float, Float>,
        scale: Triple<Float, Float, Float>,
        color: RenderColor,
        rotationY: Float = 0f,
        roughness: Float = 0.8f,
        emissive: RenderColor? = null,
        layer: String? = null,
    ): RenderEntity = RenderEntity(
        id = id,
        mesh = RenderMeshKind.CAPSULE,
        position = RenderVector3(center.first.toDouble(), center.second.toDouble(), center.third.toDouble()),
        rotation = RenderVector3(0.0, rotationY.toDouble(), 0.0),
        scale = RenderVector3(scale.first.toDouble(), scale.second.toDouble(), scale.third.toDouble()),
        baseColor = color,
        roughness = roughness,
        emissive = emissive,
        layer = layer,
    )

    private fun sphere(
        id: String,
        position: org.oncraft.physics.jolt.Vec3,
        scale: Float,
        color: RenderColor,
        metallic: Float,
        roughness: Float,
        emissive: RenderColor?,
        layer: String?,
    ): RenderEntity = sphereEntity(
        id = id,
        position = position,
        scale = scale,
        color = color,
        metallic = metallic,
        roughness = roughness,
        emissive = emissive,
        layer = layer,
    )

    private fun sphereEntity(
        id: String,
        position: org.oncraft.physics.jolt.Vec3,
        scale: Float,
        color: RenderColor,
        roughness: Float = 0.5f,
        metallic: Float = 0f,
        emissive: RenderColor? = null,
        layer: String? = null,
    ): RenderEntity = RenderEntity(
        id = id,
        mesh = RenderMeshKind.SPHERE,
        position = position.toRender(),
        scale = RenderVector3(scale.toDouble(), scale.toDouble(), scale.toDouble()),
        baseColor = color,
        metallic = metallic,
        roughness = roughness,
        emissive = emissive,
        layer = layer,
    )

    private fun org.oncraft.physics.jolt.Vec3.toRender(): RenderVector3 =
        RenderVector3(x.toDouble(), y.toDouble(), z.toDouble())

    private fun degrees(radians: Float): Double = Math.toDegrees(radians.toDouble())

    private fun positiveDegrees(value: Double): Double {
        val result = value % 360.0
        return if (result < 0.0) result + 360.0 else result
    }

    private fun normalizeDegrees(value: Double): Double {
        var result = value % 360.0
        if (result > 180.0) result -= 360.0
        if (result < -180.0) result += 360.0
        return result
    }

    private val OAK_DARK = RenderColor(0.3f, 0.2f, 0.13f)
    private val IRON = RenderColor(0.28f, 0.3f, 0.33f)
    private val IRON_DARK = RenderColor(0.19f, 0.2f, 0.22f)
    private val GOLD = RenderColor(0.83f, 0.68f, 0.33f)
    private val CRIMSON = RenderColor(0.56f, 0.18f, 0.17f)
    private val ARCANE_CORE = RenderColor(0.56f, 0.94f, 1f)
    private val ARCANE_GLOW = RenderColor(0.3f, 0.72f, 0.95f)
    private val GLOAM_RAIDER = RenderColor(0.22f, 0.26f, 0.21f)
    private val GLOAM_CHAMPION = RenderColor(0.32f, 0.17f, 0.18f)
    private val GLOAM_HOOD = RenderColor(0.14f, 0.15f, 0.14f)
    private val GLOAM_FACE = RenderColor(0.62f, 0.56f, 0.48f)
    private val GLOAM_EMBER = RenderColor(0.9f, 0.42f, 0.16f)
    private val GLOAM_BLADE = RenderColor(0.52f, 0.54f, 0.57f)
    private val GLOAM_SLAIN = RenderColor(0.16f, 0.17f, 0.16f)
}
