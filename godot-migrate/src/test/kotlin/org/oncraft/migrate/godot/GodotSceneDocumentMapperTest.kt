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
                SceneExportNode(path = "/Root/Sun", name = "Sun", type = "DirectionalLight3D"),
            ),
            lights = listOf(SceneExportLight(path = "/Root/Sun", type = "DirectionalLight3D", energy = 1.5)),
            cameras = emptyList(),
            scripts = listOf(SceneExportScript(node = "/Root", path = "res://scripts/main.gd", type = "GDScript")),
            collisionHints = listOf(SceneExportCollision(node = "/Root", shape = "BoxShape3D", supported = false)),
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
        assertTrue(doc.metadata.tags.contains("godot"))
    }
}
