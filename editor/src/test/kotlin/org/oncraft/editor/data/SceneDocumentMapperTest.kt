package org.oncraft.editor.data

import com.fasterxml.jackson.databind.node.TextNode
import org.junit.jupiter.api.Test
import org.oncraft.editor.state.EditorUiState
import org.oncraft.scene.model.SceneComponent
import org.oncraft.scene.model.SceneDocument
import org.oncraft.scene.model.SceneEntity
import org.oncraft.scene.model.ScenePropertyValue
import org.oncraft.scene.model.SceneTransform
import org.oncraft.scene.model.SceneValueType
import org.oncraft.scene.model.SceneVector3
import org.oncraft.scene.reflection.BuiltInSceneDescriptors
import org.oncraft.scene.reflection.SceneComponentDescriptor
import org.oncraft.scene.reflection.SceneInspector
import org.oncraft.scene.reflection.ScenePropertyDescriptor
import org.oncraft.scene.reflection.SceneReflectionRegistry
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SceneDocumentMapperTest {

    @Test
    fun `document maps to a parentId and order tree`() {
        val scene = SceneDocumentMapper().map(document(), "mapped.scene.json")

        assertFalse(scene.demo)
        assertEquals("mapped", scene.id)
        assertEquals("Mapped Scene", scene.name)
        assertEquals("mapped.scene.json", scene.file)

        val world = assertNotNull(scene.node("world"))
        assertEquals(listOf("water", "terrain", "hidden"), world.children.map { it.id })
        assertEquals("scene · group", world.type)
        assertEquals(true, world.visible)
        assertEquals(false, scene.node("hidden")?.visible)
        assertEquals(true, scene.node("water")?.visible)
    }

    @Test
    fun `node types follow the entity components and visibility follows active`() {
        val scene = SceneDocumentMapper().map(document(), "mapped.scene.json")

        assertEquals("terrain", scene.node("terrain")?.type)
        assertEquals("water", scene.node("water")?.type)
        assertEquals("entity", scene.node("hidden")?.type)
        assertEquals(false, scene.node("hidden")?.visible)
    }

    @Test
    fun `property rows use reflection labels groups defaults and typed formatting`() {
        val scene = SceneDocumentMapper().map(document(), "mapped.scene.json")
        val terrain = assertNotNull(scene.node("terrain"))
        val rows = terrain.properties.associateBy { it.label }

        assertEquals("2048 m", rows.getValue("worldSizeMeters").value)
        assertEquals("32", rows.getValue("chunksX").value)
        assertEquals("64", rows.getValue("chunksZ").value, "missing INT property uses its descriptor default")
        assertEquals("4", rows.getValue("maxLodLevels").value)
        assertEquals("Terrain", rows.getValue("worldSizeMeters").group)
        assertEquals("(1, 2, 3)", rows.getValue("position").value)
        assertEquals("Transform", rows.getValue("position").group)
        assertEquals("(1, 1, 1)", rows.getValue("scale").value, "transform scale defaults to one")

        val water = assertNotNull(scene.node("water"))
        val waterRow = water.properties.first { it.label == "waterLevel" }
        assertEquals("24.5 m", waterRow.value)
        assertEquals("Water", waterRow.group)
    }

    @Test
    fun `document components populate inspector settings only where declared`() {
        val scene = SceneDocumentMapper().map(document(), "mapped.scene.json")

        assertEquals("2,048 m", scene.worldSize)
        assertEquals("4", scene.terrain.lodRings, "maxLodLevels is a direct document value")
        assertNull(scene.terrain.lodDistance.value, "the document has no LOD distance property")
        assertNull(scene.terrain.chunkBudget.value)

        assertEquals(24.5f, scene.water.level.value)
        assertNull(scene.water.waveScale.value, "waveAmplitude is not the wave scale setting")
        assertNull(scene.water.planarReflections.value)

        assertNull(scene.vegetation.wind.value, "no vegetation component is declared")
        assertNull(scene.atmosphere.fogDensity.value, "no sky component is declared")
        assertNull(scene.atmosphere.exposure.value, "no lighting component is declared")
        assertNull(scene.shadows.csm.value)
    }

    @Test
    fun `lighting and sky components supply defaults through the inspector`() {
        val document = SceneDocument(
            id = "environment",
            name = "Environment",
            entities = listOf(
                SceneEntity(id = "world", components = mapOf(
                    "lighting" to SceneComponent(
                        properties = mapOf("exposure" to ScenePropertyValue.float(1.15)),
                    ),
                    "sky" to SceneComponent(),
                )),
            ),
        )

        val scene = SceneDocumentMapper().map(document, "environment.scene.json")

        assertEquals(0.00035f, scene.atmosphere.fogDensity.value, "sky.fogDensity falls back to the descriptor default")
        assertEquals(1.15f, scene.atmosphere.exposure.value)
        assertEquals(true, scene.shadows.csm.value, "cascadeCount default enables CSM")
    }

    @Test
    fun `selection prefers the terrain entity when the document has one`() {
        val scene = SceneDocumentMapper().map(document(), "mapped.scene.json")

        val state = EditorUiState(scene)

        assertEquals("terrain", state.selectedNodeId)
        assertEquals("Terrain", state.selectedNode?.name)
    }

    @Test
    fun `unknown descriptors leave values null and render as em dash inputs`() {
        val registry = SceneReflectionRegistry(
            BuiltInSceneDescriptors.all + SceneComponentDescriptor(
                id = "probe",
                displayName = "Probe",
                editorGroup = "Plugins",
                properties = listOf(
                    ScenePropertyDescriptor(
                        name = "unset",
                        type = SceneValueType.FLOAT,
                        label = "Unset",
                        group = "Probe",
                    ),
                    ScenePropertyDescriptor(
                        name = "observed",
                        type = SceneValueType.FLOAT,
                        defaultValue = ScenePropertyValue.float(2.5),
                        label = "Observed",
                        group = "Probe",
                    ),
                ),
            ),
        )
        val document = SceneDocument(
            id = "unknown",
            entities = listOf(
                SceneEntity(
                    id = "probe-entity",
                    components = mapOf("probe" to SceneComponent()),
                ),
                SceneEntity(
                    id = "plugin-entity",
                    components = mapOf(
                        "third.party" to SceneComponent(
                            properties = mapOf(
                                "name" to ScenePropertyValue.string("value"),
                                "broken" to ScenePropertyValue(
                                    SceneValueType.FLOAT,
                                    TextNode("not-a-number"),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )

        val scene = SceneDocumentMapper(SceneInspector(registry)).map(document, "unknown.scene.json")
        val probe = assertNotNull(scene.node("probe-entity")).properties.associateBy { it.label }

        assertNull(probe.getValue("Unset").value)
        assertEquals("2.5", probe.getValue("Observed").value)

        val plugin = assertNotNull(scene.node("plugin-entity")).properties.associateBy { it.label }
        assertEquals("value", plugin.getValue("name").value)
        assertEquals("third.party", plugin.getValue("name").group)
        assertNull(plugin.getValue("broken").value, "malformed payloads stay unknown")
    }

    private fun document() = SceneDocument(
        id = "mapped",
        name = "Mapped Scene",
        entities = listOf(
            SceneEntity(id = "world", name = "World", order = 0),
            SceneEntity(
                id = "terrain",
                name = "Terrain",
                parentId = "world",
                order = 1,
                transform = SceneTransform(position = SceneVector3(1.0, 2.0, 3.0)),
                components = mapOf(
                    "terrain" to SceneComponent(
                        properties = mapOf(
                            "worldSizeMeters" to ScenePropertyValue.float(2048.0),
                            "chunksX" to ScenePropertyValue.integer(32),
                        ),
                    ),
                ),
            ),
            SceneEntity(
                id = "water",
                name = "Water",
                parentId = "world",
                order = 0,
                components = mapOf(
                    "water" to SceneComponent(
                        properties = mapOf(
                            "waterLevel" to ScenePropertyValue.float(24.5),
                        ),
                    ),
                ),
            ),
            SceneEntity(
                id = "hidden",
                name = "Hidden",
                parentId = "world",
                order = 2,
                active = false,
            ),
        ),
    )
}
