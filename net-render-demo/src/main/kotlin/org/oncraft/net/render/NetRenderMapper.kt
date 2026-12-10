package org.oncraft.net.render

import org.oncraft.net.mode.PlayerSnapshot
import org.oncraft.net.mode.WorldSnapshot
import org.oncraft.render.api.RenderCamera
import org.oncraft.render.api.RenderCameraMode
import org.oncraft.render.api.RenderColor
import org.oncraft.render.api.RenderEntity
import org.oncraft.render.api.RenderMeshKind
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderVector3
import org.oncraft.render.api.RenderWorldPhase
import org.oncraft.render.api.RENDER_SCHEMA_VERSION
import kotlin.math.PI

/**
 * Pure, deterministic mapping from the canonical host-authoritative [WorldSnapshot]
 * onto the additive entity/camera channel of [RenderSnapshot].
 *
 * The mapping uses no wall clock, RNG, mutable state or platform APIs:
 *
 * - players are sorted by `playerId`; entity order therefore does not depend on packet or join
 *   order;
 * - each player gets the stable id `net-player-<playerId>` and a palette colour derived from a
 *   hash of the player id, so the same player keeps its colour as the roster changes;
 * - world `x`/`y` become render `x`/`z`; the render height is fixed;
 * - the world heading is converted to a render yaw for a model whose local forward is `+Z`;
 * - the camera chases the local player, or falls back to `ORBIT` when that player is unknown;
 * - a `null` snapshot produces no [RenderSnapshot] at all, so a client that has not received
 *   world state yet publishes nothing (no entities, no camera).
 */
object NetRenderMapper {
    /** Render system id used by the native client's `system=` diagnostic. */
    const val SYSTEM_ID: String = "net-demo"

    /** Entity id prefix; the complete id is [playerEntityId]. */
    const val ENTITY_ID_PREFIX: String = "net-player-"

    /** Fixed render height (metres) of every player box. */
    const val ENTITY_HEIGHT: Double = 0.75

    /** Box half-height is [ENTITY_HEIGHT]; the box is 1.5 m tall. */
    const val ENTITY_SCALE_X: Double = 1.8
    const val ENTITY_SCALE_Y: Double = 1.5
    const val ENTITY_SCALE_Z: Double = 3.0

    const val CAMERA_DISTANCE: Double = 14.0
    const val CAMERA_HEIGHT: Double = 7.0

    const val ENTITY_LAYER: String = "net-player"

    private val PLAYER_COLORS: List<RenderColor> = listOf(
        RenderColor(r = 0.20f, g = 0.65f, b = 1.00f),
        RenderColor(r = 1.00f, g = 0.35f, b = 0.30f),
        RenderColor(r = 0.30f, g = 0.90f, b = 0.45f),
        RenderColor(r = 1.00f, g = 0.80f, b = 0.20f),
        RenderColor(r = 0.75f, g = 0.40f, b = 1.00f),
        RenderColor(r = 0.20f, g = 0.95f, b = 0.90f),
        RenderColor(r = 1.00f, g = 0.50f, b = 0.80f),
        RenderColor(r = 0.85f, g = 0.85f, b = 0.90f),
    )

    private const val TWO_PI = 2.0 * PI
    private const val COLOR_HASH_OFFSET = 0x811C9DC5.toInt()
    private const val COLOR_HASH_PRIME = 16777619

    /** `net-player-<playerId>`; player ids are already restricted to `[A-Za-z0-9_.-]`. */
    fun playerEntityId(playerId: String): String = ENTITY_ID_PREFIX + playerId

    /**
     * Stable per-player colour. Depends only on the player id, not on roster order or the tick.
     */
    fun playerColor(playerId: String): RenderColor = PLAYER_COLORS[stableColorIndex(playerId)]

    /**
     * Maps the world heading (radians, direction `(cos h, sin h)` on the world `x/y` plane) to a
     * render yaw for a model whose local forward is `+Z` on the render `x/z` plane.
     *
     * A yaw of 0 points at `+Z`; `PI / 2` points at `+X`. Therefore climbing the angle from
     * `+X` to `+Y` in the network world corresponds to decreasing the render yaw:
     * `yaw = normalize(PI / 2 - heading)`.
     */
    fun yawForHeading(heading: Double): Double = normalizeAngle(PI / 2.0 - heading)

    /**
     * Converts one canonical network snapshot into a render snapshot.
     *
     * @param snapshot latest host-authoritative world snapshot, or `null` before the first one.
     * @param localPlayerId player whose entity the camera should chase.
     * @return `null` when [snapshot] is `null`; otherwise a complete schema-v1 render snapshot.
     */
    fun map(snapshot: WorldSnapshot?, localPlayerId: String): RenderSnapshot? {
        if (snapshot == null) return null
        val players = snapshot.players.sortedBy { it.playerId }
        val entities = players.map(::entity)
        val local = players.firstOrNull { it.playerId == localPlayerId }
        val camera = if (local != null) {
            RenderCamera(
                mode = RenderCameraMode.CHASE,
                targetId = playerEntityId(local.playerId),
                distance = CAMERA_DISTANCE,
                height = CAMERA_HEIGHT,
            )
        } else {
            RenderCamera(mode = RenderCameraMode.ORBIT)
        }
        return RenderSnapshot(
            schemaVersion = RENDER_SCHEMA_VERSION,
            sequence = snapshot.tick,
            tick = snapshot.tick,
            systemId = SYSTEM_ID,
            worldPhase = RenderWorldPhase.RESOLVING,
            ships = emptyList(),
            bodies = emptyList(),
            entities = entities,
            camera = camera,
        )
    }

    /** Builds one deterministic box for [player]. */
    fun entity(player: PlayerSnapshot): RenderEntity = RenderEntity(
        id = playerEntityId(player.playerId),
        mesh = RenderMeshKind.BOX,
        position = RenderVector3(
            x = player.x,
            y = ENTITY_HEIGHT,
            z = player.y,
        ),
        rotation = RenderVector3(y = yawForHeading(player.heading)),
        scale = RenderVector3(
            x = ENTITY_SCALE_X,
            y = ENTITY_SCALE_Y,
            z = ENTITY_SCALE_Z,
        ),
        baseColor = playerColor(player.playerId),
        metallic = 0.2f,
        roughness = 0.45f,
        layer = ENTITY_LAYER,
    )

    private fun stableColorIndex(playerId: String): Int {
        var hash = COLOR_HASH_OFFSET
        for (character in playerId) {
            hash = hash xor character.code
            hash *= COLOR_HASH_PRIME
        }
        return (hash and Int.MAX_VALUE) % PLAYER_COLORS.size
    }

    private fun normalizeAngle(angle: Double): Double {
        var value = angle % TWO_PI
        if (value >= PI) value -= TWO_PI
        if (value < -PI) value += TWO_PI
        return value
    }
}
