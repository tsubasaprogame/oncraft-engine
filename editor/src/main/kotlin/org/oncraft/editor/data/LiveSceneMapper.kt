package org.oncraft.editor.data

import java.util.Locale
import org.oncraft.editor.model.AtmosphereSettings
import org.oncraft.editor.model.EditorScene
import org.oncraft.editor.model.NodeKind
import org.oncraft.editor.model.NodeProperty
import org.oncraft.editor.model.NumberField
import org.oncraft.editor.model.SceneNode
import org.oncraft.editor.model.SceneStats
import org.oncraft.editor.model.ShadowSettings
import org.oncraft.editor.model.TerrainSettings
import org.oncraft.editor.model.ToggleSetting
import org.oncraft.editor.model.VegetationSettings
import org.oncraft.editor.model.WaterSettings
import org.oncraft.render.api.RenderBody
import org.oncraft.render.api.RenderJumpPoint
import org.oncraft.render.api.RenderShip
import org.oncraft.render.api.RenderSnapshot

/**
 * Maps the versioned render contract into the editor's read-only scene model.
 *
 * The render snapshot only carries system identity, bodies, ships, jump points
 * and a small amount of state. Everything the editor would normally read from
 * an editor API (terrain, splat layers, material toggles, GPU timings) is left
 * `null` and therefore renders as `—`. Demo numbers are never substituted.
 */
class LiveSceneMapper {

    fun map(snapshot: RenderSnapshot): EditorScene {
        val bodyNodes = snapshot.bodies.sortedBy { it.id }.map(::bodyNode)
        val shipNodes = snapshot.ships.sortedBy { it.id }.map(::shipNode)
        val jumpNodes = snapshot.jumpPoints.sortedBy { it.id }.map(::jumpPointNode)

        val worldChildren = buildList {
            add(
                folder(
                    id = "bodies",
                    name = "Bodies",
                    count = bodyNodes.size,
                    children = bodyNodes,
                ),
            )
            add(
                folder(
                    id = "ships",
                    name = "Ships",
                    count = shipNodes.size,
                    children = shipNodes,
                ),
            )
            if (jumpNodes.isNotEmpty()) {
                add(
                    folder(
                        id = "jumpPoints",
                        name = "Jump Points",
                        count = jumpNodes.size,
                        children = jumpNodes,
                    ),
                )
            }
        }

        val root = SceneNode(
            id = "world",
            name = snapshot.systemId,
            type = "snapshot",
            kind = NodeKind.SCENE,
            children = worldChildren,
        )

        return EditorScene(
            id = snapshot.systemId,
            name = snapshot.systemId,
            file = "render contract v1 · seq ${snapshot.sequence}",
            worldSize = null,
            demo = false,
            nodes = listOf(root),
            terrain = terrain(),
            splatLayers = emptyList(),
            surface = emptyMap(),
            shadows = shadows(),
            water = water(),
            vegetation = vegetation(),
            atmosphere = atmosphere(),
            stats = SceneStats(
                triangles = null,
                lodRings = null,
                vram = null,
                frameMs = null,
                fps = null,
                backend = null,
                sequence = snapshot.sequence.toString(),
                tick = snapshot.tick.toString(),
                phase = snapshot.worldPhase.name.lowercase(Locale.US),
                bodies = snapshot.bodies.size.toString(),
                ships = snapshot.ships.size.toString(),
            ),
            assets = emptyList(),
            console = emptyList(),
        )
    }

    private fun folder(
        id: String,
        name: String,
        count: Int,
        children: List<SceneNode>,
    ) = SceneNode(
        id = id,
        name = name,
        type = count.toString(),
        kind = NodeKind.FOLDER,
        children = children,
    )

    private fun bodyNode(body: RenderBody) = SceneNode(
        id = "body:${body.id}",
        name = body.id,
        type = body.kind.name.lowercase(Locale.US),
        kind = NodeKind.ENTITY,
        properties = listOf(
            NodeProperty("Kind", body.kind.name.lowercase(Locale.US)),
            NodeProperty("Model", body.modelId.ifBlank { null }),
            NodeProperty("Radius", format(body.radius)),
            NodeProperty("Position", "${format(body.position.x)}, ${format(body.position.y)}"),
            NodeProperty("Orbit radius", body.orbitRadius?.let(::format)),
            NodeProperty("Orbit parent", body.orbitParentId),
        ),
    )

    private fun shipNode(ship: RenderShip) = SceneNode(
        id = "ship:${ship.id}",
        name = ship.id,
        type = ship.modelId.ifBlank { "ship" },
        kind = NodeKind.ENTITY,
        properties = listOf(
            NodeProperty("Role", if (ship.player) "player" else "npc"),
            NodeProperty("Model", ship.modelId.ifBlank { null }),
            NodeProperty("Hull", "${ship.hullHp} / ${ship.maxHullHp}"),
            NodeProperty("Shield", "${ship.shieldHp} / ${ship.maxShieldHp}"),
            NodeProperty("Speed", format(ship.speed.toFloat())),
            NodeProperty("Heading", format(ship.heading.toFloat())),
            NodeProperty("Position", "${format(ship.position.x)}, ${format(ship.position.y)}"),
            NodeProperty(
                "Autopilot",
                ship.autopilotTarget?.let { "${format(it.x)}, ${format(it.y)}" },
            ),
            NodeProperty("Modules", ship.modules.size.toString()),
            NodeProperty("Weapons", ship.weapons.size.toString()),
        ),
    )

    private fun jumpPointNode(point: RenderJumpPoint) = SceneNode(
        id = "jump:${point.id}",
        name = point.id,
        type = point.targetSystemId,
        kind = NodeKind.ENTITY,
        properties = listOf(
            NodeProperty("Target system", point.targetSystemId),
            NodeProperty("Radius", format(point.radius)),
            NodeProperty("Position", "${format(point.position.x)}, ${format(point.position.y)}"),
        ),
    )

    private fun terrain() = TerrainSettings(
        lodDistance = unknownNumber("terrain.lodDistance", "LOD distance", 200f, 4000f, 50f, " m"),
        chunkBudget = unknownNumber("terrain.chunkBudget", "Chunk budget", 64f, 1024f, 32f, " chunks"),
        chunkSize = null,
        lodRings = null,
        heightmap = null,
        splatCache = null,
    )

    private fun shadows() = ShadowSettings(
        cascadeDistance = unknownNumber("shadows.cascadeDistance", "Cascade distance", 400f, 4000f, 100f, " m"),
        csm = ToggleSetting("shadows.csm", "CSM shadows", "cascades / PCF", null),
    )

    private fun water() = WaterSettings(
        level = unknownNumber("water.level", "Water level", -20f, 80f, 0.5f, " m", decimals = 1),
        waveScale = unknownNumber("water.wave", "Wave scale", 0.2f, 3f, 0.1f, "", decimals = 1),
        planarReflections = ToggleSetting("water.planar", "Planar reflections", "half-res probe", null),
    )

    private fun vegetation() = VegetationSettings(
        density = unknownNumber("veg.density", "Density", 0f, 100f, 1f, " %"),
        lod = unknownNumber("veg.lod", "Vegetation LOD", 40f, 600f, 10f, " m"),
        wind = unknownNumber("veg.wind", "Wind strength", 0f, 1f, 0.05f, "", decimals = 2),
        imposters = ToggleSetting("veg.imposters", "Imposters", "beyond LOD distance", null),
    )

    private fun atmosphere() = AtmosphereSettings(
        fogDensity = unknownNumber("atmosphere.fog", "Fog density", 0f, 0.05f, 0.001f, "", decimals = 3),
        fogHeight = unknownNumber("atmosphere.fogHeight", "Height falloff", 40f, 600f, 10f, " m"),
        sunAzimuth = unknownNumber("atmosphere.sun", "Sun azimuth", 0f, 360f, 1f, "°"),
        exposure = unknownNumber("atmosphere.exposure", "Exposure", 0.5f, 2f, 0.05f, "", decimals = 2),
        volumetricFog = ToggleSetting("atmosphere.volumetric", "Volumetric fog", "froxel grid", null),
    )

    private fun unknownNumber(
        key: String,
        label: String,
        min: Float,
        max: Float,
        step: Float,
        unit: String,
        decimals: Int = 0,
    ) = NumberField(key, label, null, min, max, step, unit, decimals)

    private fun format(value: Float): String = String.format(Locale.US, "%.2f", value)
}
