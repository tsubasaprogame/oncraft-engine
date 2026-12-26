package org.oncraft.migrate.godot

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GodotSceneDocumentMapperTest {
    @Test
    fun `maps exported manifest nodes to scene document draft`() {
        val scene = SceneExportScene(
            path = "scenes/Main.tscn",
            status = SceneExportStatus.SUCCEEDED,
            glb = "Main.glb",
            nodes = listOf(
                SceneExportNode(path = "/Root", name = "Root", type = "Node3D"),
                SceneExportNode(
                    path = "/Root/Sun",
                    name = "Sun",
                    type = "DirectionalLight3D",
                    transform = SceneExportTransform(
                        position = listOf(1.0, 2.5, -3.0),
                        rotation = listOf(0.0, 90.0, 45.0),
                        scale = listOf(1.0, 1.0, 1.0),
                    ),
                ),
            ),
            lights = listOf(SceneExportLight(path = "/Root/Sun", type = "DirectionalLight3D", energy = 1.5)),
            cameras = emptyList(),
            scripts = listOf(SceneExportScript(node = "/Root", path = "res://scripts/main.gd", type = "GDScript")),
            collisionHints = listOf(SceneExportCollision(node = "/Root", shape = "BoxShape3D", supported = false)),
            gltf = SceneExportGltfSummary(
                assetVersion = "2.0",
                nodeCount = 4,
                meshCount = 2,
                materialCount = 1,
                imageCount = 1,
                lightCount = 1,
                materials = listOf(SceneExportGltfMaterial(name = "Hull")),
                images = listOf(SceneExportGltfImage(name = "HullNormal")),
                lights = listOf(SceneExportGltfLight(name = "SunLight")),
                extensionsUsed = listOf("KHR_materials_unlit"),
            ),
        )

        val doc = GodotSceneDocumentMapper.map(scene, "demo")

        assertEquals("main", doc.id)
        assertEquals("Main", doc.name)
        assertEquals(2, doc.entities.size)
        val root = doc.entities.first { it.name == "Root" }
        val sun = doc.entities.first { it.name == "Sun" }
        assertEquals(null, root.parentId)
        assertEquals(root.id, sun.parentId)
        assertEquals("res://scripts/main.gd", root.metadata["godot.script"])
        assertEquals("BoxShape3D", root.metadata["godot.collision.shape"])
        assertEquals("1.5", sun.metadata["godot.light.energy"])
        assertEquals(1.5, sun.component("light")?.properties?.get("energy")?.value?.asDouble())
        val rootCollision = root.component("collision")
        assertTrue(rootCollision != null)
        assertEquals("BoxShape3D", rootCollision!!.properties["shape"]?.value?.asText())
        assertEquals(false, rootCollision.properties["supported"]?.value?.asBoolean())
        assertEquals(1.0, sun.transform.position.x)
        assertEquals(2.5, sun.transform.position.y)
        assertEquals(-3.0, sun.transform.position.z)
        assertEquals(90.0, sun.transform.rotation.y)
        assertEquals(1.0, sun.transform.scale.z)
        assertEquals(org.oncraft.scene.model.SceneTransform.IDENTITY, root.transform)
        assertEquals("2.0", root.metadata["godot.gltf.assetVersion"])
        assertEquals("4", root.metadata["godot.gltf.nodeCount"])
        assertEquals("1", root.metadata["godot.gltf.materialCount"])
        assertEquals("Hull", root.metadata["godot.gltf.materials"])
        assertEquals("HullNormal", root.metadata["godot.gltf.images"])
        assertEquals("SunLight", root.metadata["godot.gltf.lights"])
        assertEquals("KHR_materials_unlit", root.metadata["godot.gltf.extensionsUsed"])
        assertTrue(doc.metadata.tags.contains("godot"))
    }
}
