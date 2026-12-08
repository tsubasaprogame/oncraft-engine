package org.oncraft.editor.data

import java.math.BigDecimal
import org.oncraft.editor.model.AtmosphereSettings
import org.oncraft.editor.model.EditorAsset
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
import org.oncraft.editor.model.formatNumber
import org.oncraft.scene.model.SceneDocument
import org.oncraft.scene.model.SceneEntity
import org.oncraft.scene.model.ScenePropertyValue
import org.oncraft.scene.model.SceneValueType
import org.oncraft.scene.reflection.BuiltInSceneDescriptors
import org.oncraft.scene.reflection.SceneInspector
import org.oncraft.scene.reflection.ScenePropertyDescriptor

/**
 * Maps a versioned [SceneDocument] into the editor's read-only [EditorScene].
 *
 * The document is the source of truth. Descriptor defaults are applied only for
 * components the document actually declares; when no entity carries a component
 * the corresponding inspector settings stay `null` and render as `—`.
 *
 * Formatting is deterministic (no locale-dependent grouping, no hashes, no
 * wall clock) so the same document always produces the same rows.
 */
class SceneDocumentMapper(
    private val inspector: SceneInspector = SceneInspector(),
) {

    fun map(document: SceneDocument, source: String): EditorScene {
        val settings = Settings(document)
        return EditorScene(
            id = document.id,
            name = document.name.ifBlank { document.id },
            file = source,
            worldSize = settings.worldSize(),
            demo = false,
            nodes = document.childrenOf(null).map { node(document, it) },
            terrain = settings.terrain(),
            splatLayers = emptyList(),
            surface = emptyMap(),
            shadows = settings.shadows(),
            water = settings.water(),
            vegetation = settings.vegetation(),
            atmosphere = settings.atmosphere(),
            stats = SceneStats(
                triangles = null,
                lodRings = null,
                vram = null,
                frameMs = null,
                fps = null,
                backend = null,
            ),
            assets = assets(document),
            console = emptyList(),
        )
    }

    // === tree ===

    private fun node(document: SceneDocument, entity: SceneEntity): SceneNode {
        val children = document.childrenOf(entity.id).map { node(document, it) }
        return SceneNode(
            id = entity.id,
            name = entity.name.ifBlank { entity.id },
            type = nodeType(entity, children.isNotEmpty()),
            kind = nodeKind(entity, children.isNotEmpty()),
            children = children,
            visible = entity.active,
            properties = propertyRows(entity),
        )
    }

    private fun nodeType(entity: SceneEntity, hasChildren: Boolean): String {
        val componentOrder = inspector.components().map { it.id }
        val components = entity.components.keys.sortedWith(
            compareBy({ componentOrder.indexOf(it).takeIf { index -> index >= 0 } ?: Int.MAX_VALUE }, { it }),
        )
        val base = components.joinToString("+").ifEmpty {
            if (hasChildren) "group" else "entity"
        }
        return if (entity.parentId == null) "scene · $base" else base
    }

    private fun nodeKind(entity: SceneEntity, hasChildren: Boolean): NodeKind = when {
        entity.parentId == null -> NodeKind.SCENE
        BuiltInSceneDescriptors.TERRAIN in entity.components -> NodeKind.TERRAIN
        BuiltInSceneDescriptors.WATER in entity.components -> NodeKind.WATER
        BuiltInSceneDescriptors.VEGETATION in entity.components -> NodeKind.VEGETATION
        BuiltInSceneDescriptors.LIGHTING in entity.components -> NodeKind.LIGHTING
        BuiltInSceneDescriptors.SKY in entity.components -> NodeKind.SKY
        hasChildren -> NodeKind.FOLDER
        else -> NodeKind.ENTITY
    }

    // === property rows ===

    private fun propertyRows(entity: SceneEntity): List<NodeProperty> {
        val rows = mutableListOf<NodeProperty>()
        val known = inspector.components().map { it.id }
        if (BuiltInSceneDescriptors.TRANSFORM in known) {
            addDescriptorRows(rows, entity, BuiltInSceneDescriptors.TRANSFORM)
        }
        known
            .filter { it != BuiltInSceneDescriptors.TRANSFORM && entity.components.containsKey(it) }
            .forEach { componentId -> addDescriptorRows(rows, entity, componentId) }

        // Unknown/plugin components have no descriptors and no defaults. Their
        // stored values are shown verbatim; malformed payloads stay null.
        entity.components.keys
            .filter { inspector.component(it) == null }
            .sorted()
            .forEach { componentId ->
                entity.components.getValue(componentId).properties.toSortedMap().forEach { (name, value) ->
                    rows += NodeProperty(
                        label = name,
                        value = formatValue(value, null),
                        group = componentId,
                    )
                }
            }
        return rows
    }

    private fun addDescriptorRows(
        rows: MutableList<NodeProperty>,
        entity: SceneEntity,
        componentId: String,
    ) {
        inspector.fields(componentId).forEach { field ->
            rows += NodeProperty(
                label = field.label.ifBlank { field.name },
                value = formatValue(
                    inspector.currentValue(entity, componentId, field.name),
                    field.descriptor,
                ),
                group = field.group.ifBlank { field.componentName },
            )
        }
    }

    private fun formatValue(
        value: ScenePropertyValue?,
        descriptor: ScenePropertyDescriptor?,
    ): String? {
        if (value == null || !value.isValid()) return null
        val unit = descriptor?.unit.orEmpty()
        return when (value.type) {
            SceneValueType.FLOAT -> value.number?.let(::formatNumber)?.plus(unit)
            SceneValueType.INT -> value.integer?.let { number -> "$number$unit" }
            SceneValueType.BOOL -> value.boolean?.let { flag -> if (flag) "true" else "false" }
            SceneValueType.STRING, SceneValueType.ENUM -> value.text
            SceneValueType.VECTOR3 -> value.vector?.let { vector ->
                "(${formatNumber(vector.x)}, ${formatNumber(vector.y)}, ${formatNumber(vector.z)})"
            }
            SceneValueType.ASSET -> value.assetRef?.let { ref ->
                ref.custom?.takeIf { it.isNotBlank() } ?: ref.standard?.takeIf { it.isNotBlank() }
            }
        }
    }

    private fun formatNumber(value: Double): String? {
        if (!value.isFinite()) return null
        if (value == 0.0) return "0"
        return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()
    }

    // === scene-level settings ===

    private fun assets(document: SceneDocument): List<EditorAsset> = document.entities
        .flatMap { entity ->
            entity.assets.toSortedMap().map { (slot, ref) ->
                val name = ref.custom?.takeIf { it.isNotBlank() }
                    ?: ref.standard?.takeIf { it.isNotBlank() }
                    ?: slot
                EditorAsset(
                    id = "${entity.id}/$slot",
                    name = name,
                    meta = "${entity.name} · $slot",
                    category = org.oncraft.editor.model.AssetCategory.ALL,
                    accent = 0xFF5F8B4C,
                )
            }
        }

    /**
     * Reads values from the entity that actually declares a component. Missing
     * properties fall back to the descriptor default, mirroring
     * [SceneInspector.currentValue]. If no entity declares the component, the
     * whole setting group stays unknown.
     */
    private inner class Settings(private val document: SceneDocument) {

        fun worldSize(): String? = number(BuiltInSceneDescriptors.TERRAIN, "worldSizeMeters")
            ?.let { value -> formatNumber(value.toFloat(), 0, " m") }

        fun terrain() = TerrainSettings(
            lodDistance = unknownNumber("terrain.lodDistance", "LOD distance", 200f, 4000f, 50f, " m"),
            chunkBudget = unknownNumber("terrain.chunkBudget", "Chunk budget", 64f, 1024f, 32f, " chunks"),
            chunkSize = null,
            lodRings = integer(BuiltInSceneDescriptors.TERRAIN, "maxLodLevels")?.toString(),
            heightmap = null,
            splatCache = null,
        )

        fun shadows() = ShadowSettings(
            cascadeDistance = unknownNumber("shadows.cascadeDistance", "Cascade distance", 400f, 4000f, 100f, " m"),
            csm = ToggleSetting(
                key = "shadows.csm",
                label = "CSM shadows",
                detail = "cascades from lighting component",
                value = integer(BuiltInSceneDescriptors.LIGHTING, "cascadeCount")?.let { it >= 1 },
            ),
        )

        fun water() = WaterSettings(
            level = numberField(
                key = "water.level",
                label = "Water level",
                value = number(BuiltInSceneDescriptors.WATER, "waterLevel"),
                min = -20f,
                max = 80f,
                step = 0.5f,
                unit = " m",
                decimals = 1,
            ),
            waveScale = unknownNumber("water.wave", "Wave scale", 0.2f, 3f, 0.1f, "", decimals = 1),
            planarReflections = ToggleSetting(
                key = "water.planar",
                label = "Planar reflections",
                detail = "half-res probe",
                value = null,
            ),
        )

        fun vegetation() = VegetationSettings(
            density = unknownNumber("veg.density", "Density", 0f, 100f, 1f, " %"),
            lod = unknownNumber("veg.lod", "Vegetation LOD", 40f, 600f, 10f, " m"),
            wind = numberField(
                key = "veg.wind",
                label = "Wind strength",
                value = number(BuiltInSceneDescriptors.VEGETATION, "windStrength"),
                min = 0f,
                max = 1f,
                step = 0.05f,
                decimals = 2,
            ),
            imposters = ToggleSetting(
                key = "veg.imposters",
                label = "Imposters",
                detail = "beyond LOD distance",
                value = null,
            ),
        )

        fun atmosphere() = AtmosphereSettings(
            fogDensity = numberField(
                key = "atmosphere.fog",
                label = "Fog density",
                value = number(BuiltInSceneDescriptors.SKY, "fogDensity"),
                min = 0f,
                max = 0.05f,
                step = 0.001f,
                decimals = 5,
            ),
            fogHeight = unknownNumber("atmosphere.fogHeight", "Height falloff", 40f, 600f, 10f, " m"),
            sunAzimuth = unknownNumber("atmosphere.sun", "Sun azimuth", 0f, 360f, 1f, "°"),
            exposure = numberField(
                key = "atmosphere.exposure",
                label = "Exposure",
                value = number(BuiltInSceneDescriptors.LIGHTING, "exposure"),
                min = 0.5f,
                max = 2f,
                step = 0.05f,
                decimals = 2,
            ),
            volumetricFog = ToggleSetting(
                key = "atmosphere.volumetric",
                label = "Volumetric fog",
                detail = "froxel grid",
                value = null,
            ),
        )

        private fun number(componentId: String, property: String): Double? =
            value(componentId, property)?.number

        private fun integer(componentId: String, property: String): Int? =
            value(componentId, property)?.integer

        private fun value(componentId: String, property: String): ScenePropertyValue? {
            val owners = document.entities.filter { it.component(componentId) != null }
            if (owners.isEmpty()) return null
            owners.firstNotNullOfOrNull { entity -> entity.property(componentId, property) }?.let {
                return it
            }
            return inspector.currentValue(owners.first(), componentId, property)
        }

        private fun numberField(
            key: String,
            label: String,
            value: Double?,
            min: Float,
            max: Float,
            step: Float,
            unit: String = "",
            decimals: Int = 0,
        ) = NumberField(key, label, value?.toFloat(), min, max, step, unit, decimals)

        private fun unknownNumber(
            key: String,
            label: String,
            min: Float,
            max: Float,
            step: Float,
            unit: String,
            decimals: Int = 0,
        ) = NumberField(key, label, null, min, max, step, unit, decimals)
    }
}
