package org.oncraft.template

import org.oncraft.ecs.EcsWorld
import org.oncraft.render.api.RENDER_SCHEMA_VERSION
import org.oncraft.render.api.RenderCamera
import org.oncraft.render.api.RenderCameraMode
import org.oncraft.render.api.RenderColor
import org.oncraft.render.api.RenderEntity
import org.oncraft.render.api.RenderMeshKind
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderVector3
import org.oncraft.render.api.RenderWorldPhase
import kotlin.math.cos
import kotlin.math.sin

/**
 * Maps the template [EcsWorld] onto the additive schema-v1 entity/camera channel of
 * [RenderSnapshot].
 *
 * Entity order is fixed: one floor, [ARENA_MARKER_COUNT] arena markers, pickups sorted by serial
 * and the player last. Gameplay coordinates map to render `(x, height, z)` with `y` as the game
 * plane. No renderer, domain or render-contract field is added.
 */
object TemplateScene {
    const val SYSTEM_ID: String = "template-demo"
    const val PLAYER_ID: String = "player"
    const val ARENA_FLOOR_ID: String = "arena-floor"
    const val ARENA_MARKER_ID_PREFIX: String = "arena-marker-"
    const val PICKUP_ID_PREFIX: String = "pickup-"

    const val ARENA_MARKER_COUNT: Int = 16
    const val ARENA_MARKER_RADIUS: Double = 9.0

    private const val PLAYER_HEIGHT: Double = 0.7
    private const val PICKUP_HEIGHT: Double = 0.85

    val CHASE_CAMERA: RenderCamera = RenderCamera(
        mode = RenderCameraMode.CHASE,
        targetId = PLAYER_ID,
        distance = 16.0,
        height = 10.0,
    )

    fun pickupEntityId(serial: Long): String = PICKUP_ID_PREFIX + serial

    fun snapshot(sequence: Long, tick: Long, world: EcsWorld): RenderSnapshot = RenderSnapshot(
        schemaVersion = RENDER_SCHEMA_VERSION,
        sequence = sequence,
        tick = tick,
        systemId = SYSTEM_ID,
        worldPhase = RenderWorldPhase.RESOLVING,
        ships = emptyList(),
        bodies = emptyList(),
        entities = entitiesFor(world),
        camera = CHASE_CAMERA,
    )

    fun entitiesFor(world: EcsWorld): List<RenderEntity> {
        val entities = ArrayList<RenderEntity>(
            1 + ARENA_MARKER_COUNT + TemplateSimulation.MAX_PICKUPS + 1,
        )
        entities += arenaFloor()
        for (index in 0 until ARENA_MARKER_COUNT) {
            entities += arenaMarker(index)
        }
        for (pickup in pickups(world)) {
            entities += pickupEntity(pickup)
        }
        entities += playerEntity(world)
        return entities
    }

    private fun pickups(world: EcsWorld): List<TemplatePickupView> =
        world.query(setOf(TemplateWorld.pickupKey))
            .mapNotNull { entity ->
                val pickup = world.get(entity, TemplateWorld.pickupKey) ?: return@mapNotNull null
                val position = world.get(entity, TemplateWorld.positionKey) ?: return@mapNotNull null
                TemplatePickupView(
                    serial = pickup.serial,
                    value = pickup.value,
                    x = position.x,
                    y = position.y,
                )
            }
            .sortedBy { it.serial }

    private fun playerEntity(world: EcsWorld): RenderEntity {
        val player = world.query(setOf(TemplateWorld.playerKey)).singleOrNull()
            ?: error("Template scene requires exactly one Player entity")
        val position = world.require(player, TemplateWorld.positionKey)
        return RenderEntity(
            id = PLAYER_ID,
            mesh = RenderMeshKind.BOX,
            position = RenderVector3(position.x, PLAYER_HEIGHT, position.y),
            scale = RenderVector3(1.2, 1.0, 1.2),
            baseColor = PLAYER_COLOR,
            metallic = 0.15f,
            roughness = 0.35f,
            emissive = PLAYER_EMISSIVE,
            layer = PLAYER_LAYER,
        )
    }

    private fun pickupEntity(pickup: TemplatePickupView): RenderEntity = RenderEntity(
        id = pickupEntityId(pickup.serial),
        mesh = RenderMeshKind.SPHERE,
        position = RenderVector3(pickup.x, PICKUP_HEIGHT, pickup.y),
        scale = RenderVector3(0.9, 0.9, 0.9),
        baseColor = PICKUP_COLORS[(pickup.value - 1).coerceIn(0, PICKUP_COLORS.lastIndex)],
        metallic = 0.45f,
        roughness = 0.2f,
        emissive = PICKUP_EMISSIVE,
        layer = PICKUP_LAYER,
    )

    private fun arenaFloor(): RenderEntity = RenderEntity(
        id = ARENA_FLOOR_ID,
        mesh = RenderMeshKind.BOX,
        position = RenderVector3(0.0, -0.1, 0.0),
        scale = RenderVector3(20.0, 0.1, 20.0),
        baseColor = RenderColor(r = 0.10f, g = 0.13f, b = 0.16f),
        metallic = 0.05f,
        roughness = 0.95f,
        layer = ARENA_LAYER,
    )

    private fun arenaMarker(index: Int): RenderEntity {
        val angle = 2.0 * Math.PI * index.toDouble() / ARENA_MARKER_COUNT.toDouble()
        return RenderEntity(
            id = ARENA_MARKER_ID_PREFIX + index.toString().padStart(2, '0'),
            mesh = RenderMeshKind.BOX,
            position = RenderVector3(
                cos(angle) * ARENA_MARKER_RADIUS,
                0.02,
                sin(angle) * ARENA_MARKER_RADIUS,
            ),
            scale = RenderVector3(0.7, 0.08, 0.7),
            baseColor = if (index % 2 == 0) MARKER_COLOR_A else MARKER_COLOR_B,
            metallic = 0.1f,
            roughness = 0.8f,
            layer = ARENA_LAYER,
        )
    }

    private const val PLAYER_LAYER: String = "player"
    private const val PICKUP_LAYER: String = "pickup"
    private const val ARENA_LAYER: String = "arena"

    private val PLAYER_COLOR = RenderColor(r = 0.20f, g = 0.75f, b = 0.95f)
    private val PLAYER_EMISSIVE = RenderColor(r = 0.05f, g = 0.20f, b = 0.30f)
    private val PICKUP_EMISSIVE = RenderColor(r = 0.22f, g = 0.16f, b = 0.02f)
    private val MARKER_COLOR_A = RenderColor(r = 0.42f, g = 0.46f, b = 0.52f)
    private val MARKER_COLOR_B = RenderColor(r = 0.24f, g = 0.28f, b = 0.34f)

    private val PICKUP_COLORS = listOf(
        RenderColor(r = 0.98f, g = 0.78f, b = 0.18f),
        RenderColor(r = 0.36f, g = 0.92f, b = 0.46f),
        RenderColor(r = 0.92f, g = 0.36f, b = 0.42f),
    )
}
