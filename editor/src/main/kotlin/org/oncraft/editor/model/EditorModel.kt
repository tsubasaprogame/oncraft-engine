package org.oncraft.editor.model

import java.util.Locale

/**
 * Read-only editor data contract for the first Compose slice.
 *
 * The editor API does not exist yet, so this shell can only consume a scene
 * snapshot. Demo snapshots are explicitly labelled. A live snapshot must leave
 * values it cannot obtain as `null`; the UI renders those as an em dash and
 * never substitutes demo numbers.
 */
data class EditorScene(
    val id: String,
    val name: String,
    val file: String,
    /** Known only when a scene manifest is attached; live render snapshots leave this null. */
    val worldSize: String?,
    val demo: Boolean,
    val nodes: List<SceneNode>,
    val terrain: TerrainSettings,
    val splatLayers: List<SplatLayer>,
    val surface: Map<String, ToggleSetting>,
    val shadows: ShadowSettings,
    val water: WaterSettings,
    val vegetation: VegetationSettings,
    val atmosphere: AtmosphereSettings,
    val stats: SceneStats,
    val assets: List<EditorAsset>,
    val console: List<ConsoleLine>,
) {
    fun node(id: String): SceneNode? = nodes.asSequence()
        .flatMap { it.flatten() }
        .firstOrNull { it.id == id }

    fun totalNodes(): Int = nodes.sumOf { it.flatten().count() }
}

enum class NodeKind { SCENE, TERRAIN, WATER, VEGETATION, LIGHTING, SKY, FOLDER, ENTITY, DATA }

data class SceneNode(
    val id: String,
    val name: String,
    val type: String,
    val kind: NodeKind,
    val children: List<SceneNode> = emptyList(),
    /** Demo visibility switch; live scene graphs must provide the real value. */
    val visible: Boolean? = null,
    /** Live values attached to this node. A null value renders as an em dash. */
    val properties: List<NodeProperty> = emptyList(),
) {
    fun flatten(): Sequence<SceneNode> = sequence {
        yield(this@SceneNode)
        children.forEach { yieldAll(it.flatten()) }
    }
}

/** One read-only property row. `null` means the source did not provide it. */
data class NodeProperty(
    val label: String,
    val value: String?,
    /** Inspector group from the scene reflection descriptor, when known. */
    val group: String? = null,
)

/** A numeric property whose value may be unknown. */
data class NumberField(
    val key: String,
    val label: String,
    val value: Float?,
    val min: Float,
    val max: Float,
    val step: Float,
    val unit: String = "",
    val decimals: Int = 0,
) {
    fun format(raw: Float? = value): String =
        raw?.let { formatNumber(it, decimals, unit) } ?: UNKNOWN

    companion object {
        const val UNKNOWN = "—"
    }
}

/** A boolean property whose value may be unknown. */
data class ToggleSetting(
    val key: String,
    val label: String,
    val detail: String,
    val value: Boolean?,
)

data class TerrainSettings(
    val lodDistance: NumberField,
    val chunkBudget: NumberField,
    val chunkSize: String?,
    val lodRings: String?,
    val heightmap: String?,
    val splatCache: String?,
)

data class SplatLayer(
    val id: String,
    val name: String,
    val detail: String,
    val weight: String?,
    val color: Long,
    val enabled: Boolean?,
)

data class ShadowSettings(
    val cascadeDistance: NumberField,
    val csm: ToggleSetting,
)

data class WaterSettings(
    val level: NumberField,
    val waveScale: NumberField,
    val planarReflections: ToggleSetting,
)

data class VegetationSettings(
    val density: NumberField,
    val lod: NumberField,
    val wind: NumberField,
    val imposters: ToggleSetting,
)

data class AtmosphereSettings(
    val fogDensity: NumberField,
    val fogHeight: NumberField,
    val sunAzimuth: NumberField,
    val exposure: NumberField,
    val volumetricFog: ToggleSetting,
)

/** Render statistics. Every field is nullable: no GPU timings are attached. */
data class SceneStats(
    val triangles: String?,
    val lodRings: String?,
    val vram: String?,
    val frameMs: String?,
    val fps: String?,
    val backend: String?,
    /** Live render-contract snapshot identity/state, when consumed from the bridge. */
    val sequence: String? = null,
    val tick: String? = null,
    val phase: String? = null,
    val bodies: String? = null,
    val ships: String? = null,
)

enum class AssetCategory(val label: String) {
    ALL("All"),
    TERRAIN("Terrain"),
    NORMAL("Normals"),
    FOLIAGE("Foliage"),
    MATERIAL("Materials"),
}

data class EditorAsset(
    val id: String,
    val name: String,
    val meta: String,
    val category: AssetCategory,
    val accent: Long,
)

enum class ConsoleLevel { INFO, WARN, ERROR, COOK }

data class ConsoleLine(
    val time: String,
    val level: ConsoleLevel,
    val message: String,
)

enum class CameraMode(val label: String) {
    PERSPECTIVE("Perspective"),
    TOP("Top"),
    FRONT("Front"),
}

enum class InspectorTab(val label: String) {
    PROPERTIES("Properties"),
    RENDER_STATS("Render stats"),
}

enum class TransportState { PLAY, PAUSE, STOP }

enum class BuildState { IDLE, COOKING }

enum class ViewportTool(val label: String) {
    SELECT("Select"),
    RAISE("Raise"),
    SMOOTH("Smooth"),
    PAINT("Paint"),
    FLATTEN("Flatten"),
    CAMERA("Camera"),
}

fun formatNumber(value: Float, decimals: Int, unit: String): String {
    val number = if (decimals == 0) {
        String.format(Locale.US, "%,.0f", value)
    } else {
        String.format(Locale.US, "%,.${decimals}f", value)
    }
    return number + unit
}
