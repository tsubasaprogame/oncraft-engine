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
            collisionHints = listOf(
                SceneExportCollision(
                    node = "/Root",
                    shape = "BoxShape3D",
                    supported = false,
                    note = "recreate in Jolt",
                    parameters = mapOf("size" to "Vec3(1, 2, 3)", "margin" to 0.04),
                ),
            ),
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
        assertEquals("GDScript", root.metadata["godot.script.type"])
        assertEquals("BoxShape3D", root.metadata["godot.collision.shape"])
        assertEquals("recreate in Jolt", root.metadata["godot.collision.note"])
        assertEquals("margin=0.04;size=Vec3(1, 2, 3)", root.metadata["godot.collision.parameters"])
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

    @Test
    fun `maps diagnostics and keeps empty manifest root with model asset`() {
        val scene = SceneExportScene(
            path = "scenes/Empty.tscn",
            status = "failed",
            glb = "Empty.glb",
            error = "godot exited with code 1",
            rootType = "Node3D",
            nodeCount = 3,
            nodeTypes = listOf(SceneTypeCount("Node3D", 2), SceneTypeCount("CustomNode", 1)),
            unsupportedNodes = listOf(
                SceneExportUnsupportedNode(
                    path = "/Root/Custom",
                    type = "CustomNode",
                    reason = "unsupported type",
                ),
            ),
            unsupportedResources = listOf(
                SceneExportUnsupportedResource(
                    id = "res1",
                    type = "ShaderMaterial",
                    path = "res://materials/hull.tres",
                    external = true,
                    reason = "shader not mapped",
                ),
                SceneExportUnsupportedResource(
                    id = "embedded:2",
                    type = "Animation",
                    external = false,
                    reason = "clips not mapped",
                ),
            ),
            warnings = listOf(
                SceneExportWarning(code = "unsupported_node", file = "scenes/Empty.tscn", message = "skipped"),
                SceneExportWarning(code = "export_failed", message = "no glb"),
            ),
            gltf = SceneExportGltfSummary(assetVersion = "2.0", nodeCount = 1, meshCount = 1),
        )

        val doc = GodotSceneDocumentMapper.map(scene, "demo")

        assertEquals("empty", doc.id)
        assertEquals(1, doc.entities.size)
        val root = doc.entities.single()
        assertEquals("Empty.glb", root.assets["model"]?.standard)
        assertEquals("2.0", root.metadata["godot.gltf.assetVersion"])
        assertEquals("1", root.metadata["godot.gltf.nodeCount"])
        assertEquals("2", doc.metadata.custom["godot.warningCount"])
        assertEquals("unsupported_node,export_failed", doc.metadata.custom["godot.warnings"])
        assertEquals("1", doc.metadata.custom["godot.unsupportedNodeCount"])
        assertEquals("CustomNode@/Root/Custom", doc.metadata.custom["godot.unsupportedNodes"])
        assertEquals("2", doc.metadata.custom["godot.unsupportedResourceCount"])
        assertEquals(
            "ShaderMaterial@res://materials/hull.tres,Animation@embedded:2",
            doc.metadata.custom["godot.unsupportedResources"],
        )
        assertEquals("Empty.glb", doc.metadata.custom["godot.glb"])
        assertEquals("Node3D", doc.metadata.custom["godot.rootType"])
        assertEquals("3", doc.metadata.custom["godot.nodeCount"])
        assertEquals("Node3D:2,CustomNode:1", doc.metadata.custom["godot.nodeTypes"])
        assertEquals("godot exited with code 1", doc.metadata.custom["godot.error"])
    }

    @Test
    fun `maps gltf material and image details into root entity metadata`() {
        val gltf = SceneExportGltfSummary(
            assetVersion = "2.0",
            nodeCount = 1,
            meshCount = 1,
            materialCount = 2,
            imageCount = 2,
            materials = listOf(
                SceneExportGltfMaterial(
                    name = "Glass",
                    alphaMode = "BLEND",
                    doubleSided = true,
                    hasBaseColorFactor = true,
                    hasBaseColorTexture = true,
                    hasMetallicRoughnessTexture = true,
                    hasNormalTexture = true,
                    hasEmissiveTexture = true,
                    extensions = listOf("KHR_materials_unlit", "KHR_materials_ior"),
                ),
                SceneExportGltfMaterial(),
            ),
            images = listOf(
                SceneExportGltfImage(
                    name = "albedo",
                    mimeType = "image/png",
                    embedded = true,
                    bytes = 1024,
                ),
                SceneExportGltfImage(
                    name = "normal",
                    embedded = false,
                    uri = "textures/normal.png",
                ),
            ),
        )
        val scene = SceneExportScene(
            path = "scenes/Mats.tscn",
            status = SceneExportStatus.SUCCEEDED,
            nodes = listOf(SceneExportNode(path = "/Root", name = "Root", type = "Node3D")),
            gltf = gltf,
        )

        val doc = GodotSceneDocumentMapper.map(scene, "demo")
        val root = doc.entities.first { it.name == "Root" }
        val meta = root.metadata

        // existing aggregate keys preserved
        assertEquals("2", meta["godot.gltf.materialCount"])
        assertEquals("2", meta["godot.gltf.imageCount"])
        assertEquals("Glass", meta["godot.gltf.materials"])
        assertEquals("albedo,normal", meta["godot.gltf.images"])

        // material 0: full
        assertEquals("Glass", meta["godot.gltf.material.0.name"])
        assertEquals("BLEND", meta["godot.gltf.material.0.alphaMode"])
        assertEquals("true", meta["godot.gltf.material.0.doubleSided"])
        assertEquals("true", meta["godot.gltf.material.0.baseColorFactor"])
        assertEquals("true", meta["godot.gltf.material.0.baseColorTexture"])
        assertEquals("true", meta["godot.gltf.material.0.metallicRoughnessTexture"])
        assertEquals("true", meta["godot.gltf.material.0.normalTexture"])
        assertEquals("true", meta["godot.gltf.material.0.emissiveTexture"])
        assertEquals("KHR_materials_unlit,KHR_materials_ior", meta["godot.gltf.material.0.extensions"])

        // material 1: defaults omit optional keys
        assertTrue("godot.gltf.material.1.name" !in meta)
        assertTrue("godot.gltf.material.1.alphaMode" !in meta)
        assertEquals("false", meta["godot.gltf.material.1.doubleSided"])
        assertTrue("godot.gltf.material.1.baseColorFactor" !in meta)
        assertTrue("godot.gltf.material.1.baseColorTexture" !in meta)
        assertTrue("godot.gltf.material.1.metallicRoughnessTexture" !in meta)
        assertTrue("godot.gltf.material.1.normalTexture" !in meta)
        assertTrue("godot.gltf.material.1.emissiveTexture" !in meta)
        assertTrue("godot.gltf.material.1.extensions" !in meta)

        // image 0: embedded with mimeType+bytes
        assertEquals("albedo", meta["godot.gltf.image.0.name"])
        assertEquals("image/png", meta["godot.gltf.image.0.mimeType"])
        assertEquals("true", meta["godot.gltf.image.0.embedded"])
        assertTrue("godot.gltf.image.0.uri" !in meta)
        assertEquals("1024", meta["godot.gltf.image.0.bytes"])

        // image 1: uri reference
        assertEquals("normal", meta["godot.gltf.image.1.name"])
        assertTrue("godot.gltf.image.1.mimeType" !in meta)
        assertEquals("false", meta["godot.gltf.image.1.embedded"])
        assertEquals("textures/normal.png", meta["godot.gltf.image.1.uri"])
        assertTrue("godot.gltf.image.1.bytes" !in meta)
    }

    @Test
    fun `maps gltf material and image details into empty manifest root entity metadata`() {
        val gltf = SceneExportGltfSummary(
            assetVersion = "2.0",
            nodeCount = 1,
            meshCount = 1,
            materialCount = 2,
            imageCount = 2,
            materials = listOf(
                SceneExportGltfMaterial(
                    name = "Glass",
                    alphaMode = "BLEND",
                    doubleSided = true,
                    hasBaseColorFactor = true,
                    hasBaseColorTexture = true,
                    hasMetallicRoughnessTexture = true,
                    hasNormalTexture = true,
                    hasEmissiveTexture = true,
                    extensions = listOf("KHR_materials_unlit", "KHR_materials_ior"),
                ),
                SceneExportGltfMaterial(),
            ),
            images = listOf(
                SceneExportGltfImage(
                    name = "albedo",
                    mimeType = "image/png",
                    embedded = true,
                    bytes = 1024,
                ),
                SceneExportGltfImage(
                    name = "normal",
                    embedded = false,
                    uri = "textures/normal.png",
                ),
            ),
        )
        val scene = SceneExportScene(
            path = "scenes/EmptyMats.tscn",
            status = SceneExportStatus.SUCCEEDED,
            nodes = emptyList(),
            gltf = gltf,
        )

        val doc = GodotSceneDocumentMapper.map(scene, "demo")
        val root = doc.entities.single()
        val meta = root.metadata

        assertEquals("2", meta["godot.gltf.materialCount"])
        assertEquals("2", meta["godot.gltf.imageCount"])
        assertEquals("Glass", meta["godot.gltf.materials"])
        assertEquals("albedo,normal", meta["godot.gltf.images"])

        assertEquals("Glass", meta["godot.gltf.material.0.name"])
        assertEquals("BLEND", meta["godot.gltf.material.0.alphaMode"])
        assertEquals("true", meta["godot.gltf.material.0.doubleSided"])
        assertEquals("true", meta["godot.gltf.material.0.baseColorFactor"])
        assertEquals("true", meta["godot.gltf.material.0.baseColorTexture"])
        assertEquals("true", meta["godot.gltf.material.0.metallicRoughnessTexture"])
        assertEquals("true", meta["godot.gltf.material.0.normalTexture"])
        assertEquals("true", meta["godot.gltf.material.0.emissiveTexture"])
        assertEquals("KHR_materials_unlit,KHR_materials_ior", meta["godot.gltf.material.0.extensions"])

        assertTrue("godot.gltf.material.1.name" !in meta)
        assertTrue("godot.gltf.material.1.alphaMode" !in meta)
        assertEquals("false", meta["godot.gltf.material.1.doubleSided"])
        assertTrue("godot.gltf.material.1.baseColorFactor" !in meta)
        assertTrue("godot.gltf.material.1.baseColorTexture" !in meta)
        assertTrue("godot.gltf.material.1.metallicRoughnessTexture" !in meta)
        assertTrue("godot.gltf.material.1.normalTexture" !in meta)
        assertTrue("godot.gltf.material.1.emissiveTexture" !in meta)
        assertTrue("godot.gltf.material.1.extensions" !in meta)

        assertEquals("albedo", meta["godot.gltf.image.0.name"])
        assertEquals("image/png", meta["godot.gltf.image.0.mimeType"])
        assertEquals("true", meta["godot.gltf.image.0.embedded"])
        assertTrue("godot.gltf.image.0.uri" !in meta)
        assertEquals("1024", meta["godot.gltf.image.0.bytes"])

        assertEquals("normal", meta["godot.gltf.image.1.name"])
        assertTrue("godot.gltf.image.1.mimeType" !in meta)
        assertEquals("false", meta["godot.gltf.image.1.embedded"])
        assertEquals("textures/normal.png", meta["godot.gltf.image.1.uri"])
        assertTrue("godot.gltf.image.1.bytes" !in meta)
    }
}
