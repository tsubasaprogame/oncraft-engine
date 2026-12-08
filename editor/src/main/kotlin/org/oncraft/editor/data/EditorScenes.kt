package org.oncraft.editor.data

import org.oncraft.editor.model.AssetCategory
import org.oncraft.editor.model.AtmosphereSettings
import org.oncraft.editor.model.ConsoleLevel
import org.oncraft.editor.model.ConsoleLine
import org.oncraft.editor.model.EditorAsset
import org.oncraft.editor.model.EditorScene
import org.oncraft.editor.model.NumberField
import org.oncraft.editor.model.SceneNode
import org.oncraft.editor.model.SceneStats
import org.oncraft.editor.model.ShadowSettings
import org.oncraft.editor.model.SplatLayer
import org.oncraft.editor.model.TerrainSettings
import org.oncraft.editor.model.ToggleSetting
import org.oncraft.editor.model.VegetationSettings
import org.oncraft.editor.model.WaterSettings
import org.oncraft.editor.model.NodeKind

/**
 * Demo snapshots for the read-only editor shell.
 *
 * These values exist only to exercise layout and interaction. They are always
 * labelled `demo = true`; [unboundScene] is the opposite example and shows how
 * a live editor with missing data must render unknown values.
 */
object EditorScenes {

    val all: List<EditorScene> = listOf(
        verdantBasin(),
        coastalRidge(),
        alpinePass(),
    )

    val default: EditorScene get() = all.first()

    /** A live-shaped snapshot with no editor API attached: every value unknown. */
    val unboundScene: EditorScene = EditorScene(
        id = "unbound",
        name = "No scene attached",
        file = "unbound",
        worldSize = NumberField.UNKNOWN,
        demo = false,
        nodes = listOf(SceneNode("world", "World", "scene", NodeKind.SCENE)),
        terrain = terrain(
            lodDistance = unknownNumber("terrain.lodDistance", "LOD distance", 200f, 4000f, 50f, " m"),
            chunkBudget = unknownNumber("terrain.chunkBudget", "Chunk budget", 64f, 1024f, 32f, " chunks"),
        ),
        splatLayers = splatLayers(enabled = null),
        surface = surface(normal = null, triplanar = null),
        shadows = ShadowSettings(
            cascadeDistance = unknownNumber("shadows.cascadeDistance", "Cascade distance", 400f, 4000f, 100f, " m"),
            csm = ToggleSetting("shadows.csm", "CSM shadows", "cascades / PCF", null),
        ),
        water = WaterSettings(
            level = unknownNumber("water.level", "Water level", -20f, 80f, 0.5f, " m", decimals = 1),
            waveScale = unknownNumber("water.wave", "Wave scale", 0.2f, 3f, 0.1f, "", decimals = 1),
            planarReflections = ToggleSetting("water.planar", "Planar reflections", "half-res probe", null),
        ),
        vegetation = VegetationSettings(
            density = unknownNumber("veg.density", "Density", 0f, 100f, 1f, " %"),
            lod = unknownNumber("veg.lod", "Vegetation LOD", 40f, 600f, 10f, " m"),
            wind = unknownNumber("veg.wind", "Wind strength", 0f, 1f, 0.05f, "", decimals = 2),
            imposters = ToggleSetting("veg.imposters", "Imposters", "beyond LOD distance", null),
        ),
        atmosphere = AtmosphereSettings(
            fogDensity = unknownNumber("atmosphere.fog", "Fog density", 0f, 0.05f, 0.001f, "", decimals = 3),
            fogHeight = unknownNumber("atmosphere.fogHeight", "Height falloff", 40f, 600f, 10f, " m"),
            sunAzimuth = unknownNumber("atmosphere.sun", "Sun azimuth", 0f, 360f, 1f, "°"),
            exposure = unknownNumber("atmosphere.exposure", "Exposure", 0.5f, 2f, 0.05f, "", decimals = 2),
            volumetricFog = ToggleSetting("atmosphere.volumetric", "Volumetric fog", "froxel grid", null),
        ),
        stats = SceneStats(
            triangles = null,
            lodRings = null,
            vram = null,
            frameMs = null,
            fps = null,
            backend = null,
        ),
        assets = emptyList(),
        console = listOf(
            ConsoleLine(
                time = "—",
                level = ConsoleLevel.WARN,
                message = "editor API not attached — scene properties render as unknown",
            ),
        ),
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

    private fun verdantBasin(): EditorScene = demoScene(
        id = "verdant-basin",
        name = "Verdant Basin",
        file = "scenes/verdant-basin.scene",
        worldSize = "16 × 16 km",
        waterLevel = 24.5f,
        lodDistance = 1600f,
        vegetationDensity = 62f,
        vegetationLod = 220f,
        fogDensity = 0.015f,
        sunAzimuth = 142f,
        splatCache = "1.2 GB",
        triangles = "12.4k tris",
        vram = "2.1 GB",
        frameMs = "8.4 ms",
        fps = "118",
    )

    private fun coastalRidge(): EditorScene = demoScene(
        id = "coastal-ridge",
        name = "Coastal Ridge",
        file = "scenes/coastal-ridge.scene",
        worldSize = "12 × 12 km",
        waterLevel = 41.0f,
        lodDistance = 2200f,
        vegetationDensity = 38f,
        vegetationLod = 300f,
        fogDensity = 0.008f,
        sunAzimuth = 218f,
        splatCache = "1.5 GB",
        triangles = "18.7k tris",
        vram = "2.8 GB",
        frameMs = "9.7 ms",
        fps = "103",
    )

    private fun alpinePass(): EditorScene = demoScene(
        id = "alpine-pass",
        name = "Alpine Pass",
        file = "scenes/alpine-pass.scene",
        worldSize = "8 × 8 km",
        waterLevel = 8.0f,
        lodDistance = 3200f,
        vegetationDensity = 74f,
        vegetationLod = 260f,
        fogDensity = 0.022f,
        sunAzimuth = 96f,
        splatCache = "0.9 GB",
        triangles = "9.1k tris",
        vram = "1.6 GB",
        frameMs = "7.2 ms",
        fps = "132",
    )

    private fun demoScene(
        id: String,
        name: String,
        file: String,
        worldSize: String,
        waterLevel: Float,
        lodDistance: Float,
        vegetationDensity: Float,
        vegetationLod: Float,
        fogDensity: Float,
        sunAzimuth: Float,
        splatCache: String,
        triangles: String,
        vram: String,
        frameMs: String,
        fps: String,
    ): EditorScene {
        val terrain = terrain(
            lodDistance = NumberField(
                "terrain.lodDistance", "LOD distance", lodDistance, 200f, 4000f, 50f, " m",
            ),
            chunkBudget = NumberField(
                "terrain.chunkBudget", "Chunk budget", 256f, 64f, 1024f, 32f, " chunks",
            ),
            chunkSize = "512 m",
            lodRings = "4",
            heightmap = "2049²",
            splatCache = splatCache,
        )
        return EditorScene(
            id = id,
            name = name,
            file = file,
            worldSize = worldSize,
            demo = true,
            nodes = sceneNodes(),
            terrain = terrain,
            splatLayers = splatLayers(enabled = true),
            surface = surface(normal = true, triplanar = true),
            shadows = ShadowSettings(
                cascadeDistance = NumberField(
                    "shadows.cascadeDistance", "Cascade distance", 1200f, 400f, 4000f, 100f, " m",
                ),
                csm = ToggleSetting(
                    "shadows.csm", "CSM shadows", "4 cascades · 2048² · PCF 3×3", true,
                ),
            ),
            water = WaterSettings(
                level = NumberField(
                    "water.level", "Water level", waterLevel, -20f, 80f, 0.5f, " m", decimals = 1,
                ),
                waveScale = NumberField(
                    "water.wave", "Wave scale", 1.4f, 0.2f, 3f, 0.1f, "", decimals = 1,
                ),
                planarReflections = ToggleSetting(
                    "water.planar", "Planar reflections", "half-res probe · water plane", true,
                ),
            ),
            vegetation = VegetationSettings(
                density = NumberField(
                    "veg.density", "Density", vegetationDensity, 0f, 100f, 1f, " %",
                ),
                lod = NumberField(
                    "veg.lod", "Vegetation LOD", vegetationLod, 40f, 600f, 10f, " m",
                ),
                wind = NumberField(
                    "veg.wind", "Wind strength", 0.35f, 0f, 1f, 0.05f, "", decimals = 2,
                ),
                imposters = ToggleSetting(
                    "veg.imposters", "Imposters", "beyond LOD distance · 2 quads", true,
                ),
            ),
            atmosphere = AtmosphereSettings(
                fogDensity = NumberField(
                    "atmosphere.fog", "Fog density", fogDensity, 0f, 0.05f, 0.001f, "", decimals = 3,
                ),
                fogHeight = NumberField(
                    "atmosphere.fogHeight", "Height falloff", 180f, 40f, 600f, 10f, " m",
                ),
                sunAzimuth = NumberField(
                    "atmosphere.sun", "Sun azimuth", sunAzimuth, 0f, 360f, 1f, "°",
                ),
                exposure = NumberField(
                    "atmosphere.exposure", "Exposure", 1.15f, 0.5f, 2f, 0.05f, "", decimals = 2,
                ),
                volumetricFog = ToggleSetting(
                    "atmosphere.volumetric", "Volumetric fog", "64 m froxel grid · half res", false,
                ),
            ),
            stats = SceneStats(
                triangles = triangles,
                lodRings = "4",
                vram = vram,
                frameMs = frameMs,
                fps = fps,
                backend = "wgpu — Vulkan",
            ),
            assets = demoAssets(),
            console = demoConsole(),
        )
    }

    private fun terrain(
        lodDistance: NumberField,
        chunkBudget: NumberField,
        chunkSize: String? = null,
        lodRings: String? = null,
        heightmap: String? = null,
        splatCache: String? = null,
    ) = TerrainSettings(
        lodDistance = lodDistance,
        chunkBudget = chunkBudget,
        chunkSize = chunkSize,
        lodRings = lodRings,
        heightmap = heightmap,
        splatCache = splatCache,
    )

    private fun surface(normal: Boolean?, triplanar: Boolean?) = mapOf(
        "surface.normal" to ToggleSetting(
            "surface.normal", "Normal maps", "BC5 · 2048² · tangent space", normal,
        ),
        "surface.triplanar" to ToggleSetting(
            "surface.triplanar", "Triplanar blend", "slope threshold 34°", triplanar,
        ),
    )

    private fun splatLayers(enabled: Boolean?): List<SplatLayer> = listOf(
        SplatLayer("grass", "Grass", "albedo + normal", "46%", 0xFF5F8B4C, enabled),
        SplatLayer("rock", "Rock", "triplanar", "28%", 0xFF7A7A72, enabled),
        SplatLayer("dirt", "Dirt", "blend 1.4", "14%", 0xFF8A6B4A, enabled),
        SplatLayer("snow", "Snow", "height 1,400 m", "8%", 0xFFD9E4EA, enabled),
        SplatLayer("sand", "Sand", "shore mask", "4%", 0xFFC9B27A, enabled),
    )

    private fun sceneNodes() = listOf(
        SceneNode(
            id = "world",
            name = "World",
            type = "scene",
            kind = NodeKind.SCENE,
            children = listOf(
                SceneNode(
                    id = "terrain",
                    name = "Terrain",
                    type = "mesh",
                    kind = NodeKind.TERRAIN,
                    visible = true,
                    children = listOf(
                        SceneNode("heightfield", "Heightfield", "2049²", NodeKind.DATA),
                        SceneNode("splatLayers", "Splat Layers", "5", NodeKind.DATA),
                        SceneNode("lodRings", "LOD Rings", "4", NodeKind.DATA),
                    ),
                ),
                SceneNode("water", "Water", "volume", NodeKind.WATER, visible = true),
                SceneNode("vegetation", "Vegetation", "instanced", NodeKind.VEGETATION, visible = true),
                SceneNode("lighting", "Lighting", "env", NodeKind.LIGHTING),
                SceneNode("sky", "Sky", "env", NodeKind.SKY),
                SceneNode(
                    id = "entities",
                    name = "Entities",
                    type = "5",
                    kind = NodeKind.FOLDER,
                    children = listOf(
                        SceneNode("playerStart", "Player Start", "spawn", NodeKind.ENTITY),
                        SceneNode("rockClusterA", "Rock Cluster A", "prop", NodeKind.ENTITY),
                        SceneNode("pinePatch", "Pine Forest Patch", "veg", NodeKind.ENTITY),
                        SceneNode("watchtower", "Watchtower", "prop", NodeKind.ENTITY),
                        SceneNode("ambientAudio", "Ambient Audio Zone", "trigger", NodeKind.ENTITY),
                    ),
                ),
            ),
        ),
    )

    private fun demoAssets() = listOf(
        EditorAsset(
            "terrain_grass_albedo", "terrain_grass_albedo.png", "2048² · BC7 · 3.2 MB",
            AssetCategory.TERRAIN, 0xFF5F8B4C,
        ),
        EditorAsset(
            "terrain_rock_albedo", "terrain_rock_albedo.png", "2048² · BC7 · 2.8 MB",
            AssetCategory.TERRAIN, 0xFF7A7A72,
        ),
        EditorAsset(
            "terrain_snow_albedo", "terrain_snow_albedo.png", "2048² · BC7 · 2.1 MB",
            AssetCategory.TERRAIN, 0xFFD9E4EA,
        ),
        EditorAsset(
            "grass_normal", "grass_normal.png", "2048² · BC5 · 1.6 MB",
            AssetCategory.NORMAL, 0xFF7C8FB0,
        ),
        EditorAsset(
            "rock_normal", "rock_normal.png", "2048² · BC5 · 1.9 MB",
            AssetCategory.NORMAL, 0xFF8B7A9E,
        ),
        EditorAsset(
            "pine_cluster_01", "pine_cluster_01.fbx", "LOD0–3 · 18.4k tris",
            AssetCategory.FOLIAGE, 0xFF4E7A5B,
        ),
        EditorAsset(
            "water_surface", "water_surface.mat", "PBR · planar reflections · 6.1 MB",
            AssetCategory.MATERIAL, 0xFF3F7C93,
        ),
        EditorAsset(
            "fog_volume", "fog_volume.mat", "height fog · froxel 64",
            AssetCategory.MATERIAL, 0xFF6E8791,
        ),
    )

    private fun demoConsole() = listOf(
        ConsoleLine("19:42:07.114", ConsoleLevel.INFO, "editor shell booted — static prototype (no engine process)"),
        ConsoleLine("19:42:07.201", ConsoleLevel.INFO, "scene manifest parsed — demo asset database"),
        ConsoleLine("19:42:07.486", ConsoleLevel.WARN, "render bridge offline — viewport shows a static preview"),
        ConsoleLine("19:42:07.902", ConsoleLevel.INFO, "terrain plan — 4 LOD rings · 256 chunk budget (demo)"),
        ConsoleLine("19:42:08.014", ConsoleLevel.COOK, "asset cook skipped — demo mode · 0 errors"),
        ConsoleLine("19:42:08.230", ConsoleLevel.INFO, "FlightSession not connected — inspector values are local demo data"),
    )
}
