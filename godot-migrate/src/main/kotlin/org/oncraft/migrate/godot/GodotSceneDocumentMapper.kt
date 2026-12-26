package org.oncraft.migrate.godot

import org.oncraft.core.asset.AssetRef
import org.oncraft.scene.model.SceneComponent
import org.oncraft.scene.model.SceneDocument
import org.oncraft.scene.model.SceneEntity
import org.oncraft.scene.model.SceneFormat
import org.oncraft.scene.model.SceneIds
import org.oncraft.scene.model.SceneMetadata
import org.oncraft.scene.model.ScenePropertyValue
import org.oncraft.scene.model.SceneTransform
import org.oncraft.scene.model.SceneVector3

/**
 * Minimal mapper from a Godot scene export manifest to an OnCraft SceneDocument.
 *
 * This is intentionally conservative: the Godot export manifest carries node
 * paths/types and light/camera/script metadata plus local transforms for Node3D
 * nodes. The mapper preserves the source hierarchy, metadata and transforms so
 * the scene can be reviewed/extended in editor tooling; it does not claim
 * lossless gameplay import.
 */
object GodotSceneDocumentMapper {
    private fun vector(values: List<Double>, fallback: SceneVector3): SceneVector3 =
        if (values.size == 3 && values.all { it.isFinite() }) {
            SceneVector3(values[0], values[1], values[2])
        } else {
            fallback
        }

    private fun transformOf(node: SceneExportNode?): SceneTransform {
        val transform = node?.transform ?: return SceneTransform.IDENTITY
        return SceneTransform(
            position = vector(transform.position, SceneVector3.ZERO),
            rotation = vector(transform.rotation, SceneVector3.ZERO),
            scale = vector(transform.scale, SceneVector3.ONE),
        )
    }

    private fun gltfMetadata(summary: SceneExportGltfSummary): Map<String, String> {
        val meta = linkedMapOf<String, String>()
        summary.assetVersion?.takeIf { it.isNotBlank() }?.let { meta["godot.gltf.assetVersion"] = it }
        meta["godot.gltf.nodeCount"] = summary.nodeCount.toString()
        meta["godot.gltf.meshCount"] = summary.meshCount.toString()
        meta["godot.gltf.cameraCount"] = summary.cameraCount.toString()
        meta["godot.gltf.materialCount"] = summary.materialCount.toString()
        meta["godot.gltf.textureCount"] = summary.textureCount.toString()
        meta["godot.gltf.imageCount"] = summary.imageCount.toString()
        meta["godot.gltf.lightCount"] = summary.lightCount.toString()
        val materials = summary.materials.mapNotNull { it.name?.takeIf(String::isNotBlank) }
        if (materials.isNotEmpty()) meta["godot.gltf.materials"] = materials.joinToString(",")
        summary.materials.forEachIndexed { i, material ->
            material.name?.takeIf { it.isNotBlank() }?.let { meta["godot.gltf.material.$i.name"] = it }
            material.alphaMode?.takeIf { it.isNotBlank() }?.let { meta["godot.gltf.material.$i.alphaMode"] = it }
            meta["godot.gltf.material.$i.doubleSided"] = material.doubleSided.toString()
            if (material.hasBaseColorFactor) meta["godot.gltf.material.$i.baseColorFactor"] = "true"
            if (material.hasBaseColorTexture) meta["godot.gltf.material.$i.baseColorTexture"] = "true"
            if (material.hasMetallicRoughnessTexture) meta["godot.gltf.material.$i.metallicRoughnessTexture"] = "true"
            if (material.hasNormalTexture) meta["godot.gltf.material.$i.normalTexture"] = "true"
            if (material.hasEmissiveTexture) meta["godot.gltf.material.$i.emissiveTexture"] = "true"
            if (material.extensions.isNotEmpty()) meta["godot.gltf.material.$i.extensions"] = material.extensions.joinToString(",")
        }
        val images = summary.images.mapNotNull { it.name?.takeIf(String::isNotBlank) }
        if (images.isNotEmpty()) meta["godot.gltf.images"] = images.joinToString(",")
        summary.images.forEachIndexed { i, image ->
            image.name?.takeIf { it.isNotBlank() }?.let { meta["godot.gltf.image.$i.name"] = it }
            image.mimeType?.takeIf { it.isNotBlank() }?.let { meta["godot.gltf.image.$i.mimeType"] = it }
            meta["godot.gltf.image.$i.embedded"] = image.embedded.toString()
            image.uri?.takeIf { it.isNotBlank() }?.let { meta["godot.gltf.image.$i.uri"] = it }
            image.bytes?.let { meta["godot.gltf.image.$i.bytes"] = it.toString() }
        }
        val lights = summary.lights.mapNotNull { it.name?.takeIf(String::isNotBlank) }
        if (lights.isNotEmpty()) meta["godot.gltf.lights"] = lights.joinToString(",")
        if (summary.extensionsUsed.isNotEmpty()) {
            meta["godot.gltf.extensionsUsed"] = summary.extensionsUsed.joinToString(",")
        }
        return meta
    }

    private fun diagnosticsMetadata(scene: SceneExportScene): Map<String, String> {
        val meta = linkedMapOf<String, String>()
        scene.rootType?.takeIf { it.isNotBlank() }?.let { meta["godot.rootType"] = it }
        meta["godot.nodeCount"] = scene.nodeCount.toString()
        if (scene.nodeTypes.isNotEmpty()) {
            meta["godot.nodeTypes"] = scene.nodeTypes.joinToString(",") { "${it.type}:${it.count}" }
        }
        scene.error?.takeIf { it.isNotBlank() }?.let { meta["godot.error"] = it }
        meta["godot.warningCount"] = scene.warnings.size.toString()
        if (scene.warnings.isNotEmpty()) {
            meta["godot.warnings"] = scene.warnings.joinToString(",") { it.code }
        }
        meta["godot.unsupportedNodeCount"] = scene.unsupportedNodes.size.toString()
        if (scene.unsupportedNodes.isNotEmpty()) {
            meta["godot.unsupportedNodes"] = scene.unsupportedNodes.joinToString(",") { "${it.type}@${it.path}" }
        }
        meta["godot.unsupportedResourceCount"] = scene.unsupportedResources.size.toString()
        if (scene.unsupportedResources.isNotEmpty()) {
            meta["godot.unsupportedResources"] = scene.unsupportedResources.joinToString(",") { resource ->
                val location = resource.path?.takeIf { it.isNotBlank() } ?: resource.id
                "${resource.type}@$location"
            }
        }
        return meta
    }

    fun map(scene: SceneExportScene, projectName: String = "godot-import"): SceneDocument {
        val rootName = scene.path.substringAfterLast('/').substringBeforeLast('.').ifBlank { "scene" }
        val docId = SceneIds.slug(rootName)
        val entities = mutableListOf<SceneEntity>()
        val idByPath = LinkedHashMap<String, String>()

        fun entityId(path: String): String = idByPath.getOrPut(path) {
            val segments = path.trim('/').split('/').filter { it.isNotBlank() }
            if (segments.isEmpty()) return@getOrPut docId
            var currentParent: String? = null
            var currentId = docId
            for ((index, segment) in segments.withIndex()) {
                val partial = "/" + segments.take(index + 1).joinToString("/")
                val next = idByPath[partial]
                if (next != null) {
                    currentParent = next
                    currentId = next
                    continue
                }
                val created = SceneIds.deterministic(segment, 0, currentParent)
                idByPath[partial] = created
                val node = scene.nodes.firstOrNull { it.path == partial }
                val meta = linkedMapOf(
                    "godot.path" to partial,
                    "godot.type" to (node?.type ?: "Node"),
                )
                val components = linkedMapOf<String, SceneComponent>()
                val light = scene.lights.firstOrNull { it.path == partial }
                if (light != null) {
                    meta["godot.light.type"] = light.type
                    light.energy?.let { meta["godot.light.energy"] = it.toString() }
                    val props = linkedMapOf<String, ScenePropertyValue>(
                        "type" to ScenePropertyValue.string(light.type),
                    )
                    if (light.color.size == 3 && light.color.all { it.isFinite() }) {
                        props["color"] = ScenePropertyValue.vector(light.color[0], light.color[1], light.color[2])
                    }
                    light.energy?.let { props["energy"] = ScenePropertyValue.float(it) }
                    light.range?.let { props["range"] = ScenePropertyValue.float(it) }
                    light.shadow?.let { props["shadow"] = ScenePropertyValue.boolean(it) }
                    light.attenuation?.let { props["attenuation"] = ScenePropertyValue.float(it) }
                    light.angle?.let { props["angle"] = ScenePropertyValue.float(it) }
                    light.angleAttenuation?.let { props["angleAttenuation"] = ScenePropertyValue.float(it) }
                    light.skyMode?.let { props["skyMode"] = ScenePropertyValue.integer(it) }
                    components["light"] = SceneComponent(properties = props)
                }
                val camera = scene.cameras.firstOrNull { it.path == partial }
                if (camera != null) {
                    meta["godot.camera"] = "true"
                    camera.fov?.let { meta["godot.camera.fov"] = it.toString() }
                    val props = linkedMapOf<String, ScenePropertyValue>()
                    camera.projection?.let { props["projection"] = ScenePropertyValue.string(it) }
                    camera.fov?.let { props["fov"] = ScenePropertyValue.float(it) }
                    camera.near?.let { props["near"] = ScenePropertyValue.float(it) }
                    camera.far?.let { props["far"] = ScenePropertyValue.float(it) }
                    camera.current?.let { props["current"] = ScenePropertyValue.boolean(it) }
                    camera.size?.let { props["size"] = ScenePropertyValue.float(it) }
                    components["camera"] = SceneComponent(properties = props)
                }
                val script = scene.scripts.firstOrNull { it.node == partial }
                if (script != null) {
                    meta["godot.script"] = script.path
                    script.type?.takeIf { it.isNotBlank() }?.let { meta["godot.script.type"] = it }
                }
                val collision = scene.collisionHints.firstOrNull { it.node == partial }
                if (collision != null) {
                    meta["godot.collision.shape"] = collision.shape
                    meta["godot.collision.disabled"] = collision.disabled.toString()
                    collision.note?.takeIf { it.isNotBlank() }?.let { meta["godot.collision.note"] = it }
                    if (collision.parameters.isNotEmpty()) {
                        meta["godot.collision.parameters"] = collision.parameters.entries
                            .sortedBy { it.key }
                            .joinToString(";") { "${it.key}=${it.value}" }
                    }
                    val props = linkedMapOf<String, ScenePropertyValue>(
                        "shape" to ScenePropertyValue.string(collision.shape),
                        "supported" to ScenePropertyValue.boolean(collision.supported),
                    )
                    collision.body?.let { props["body"] = ScenePropertyValue.string(it) }
                    collision.bodyType?.let { props["bodyType"] = ScenePropertyValue.string(it) }
                    collision.disabled?.let { props["disabled"] = ScenePropertyValue.boolean(it) }
                    components["collision"] = SceneComponent(properties = props)
                }
                val assets = linkedMapOf<String, AssetRef>()
                if (index == 0 && !scene.glb.isNullOrBlank()) {
                    assets["model"] = AssetRef("model", scene.glb)
                }
                if (index == 0) {
                    scene.gltf?.let { meta.putAll(gltfMetadata(it)) }
                }
                entities += SceneEntity(
                    id = created,
                    name = segment,
                    parentId = if (index == 0) null else currentParent,
                    order = index,
                    transform = transformOf(node),
                    metadata = meta,
                    components = components,
                    assets = assets,
                )
                currentParent = created
                currentId = created
            }
            currentId
        }

        for (node in scene.nodes) {
            entityId(node.path)
        }
        // Ensure root exists even when manifest has no nodes.
        if (entities.isEmpty()) {
            val meta = linkedMapOf(
                "godot.scene" to scene.path,
                "godot.status" to scene.status,
            )
            scene.gltf?.let { meta.putAll(gltfMetadata(it)) }
            val assets = linkedMapOf<String, AssetRef>()
            if (!scene.glb.isNullOrBlank()) {
                assets["model"] = AssetRef("model", scene.glb)
            }
            entities += SceneEntity(
                id = docId,
                name = rootName,
                metadata = meta,
                assets = assets,
            )
        }

        return SceneDocument(
            version = SceneFormat.CURRENT_VERSION,
            id = docId,
            name = rootName,
            metadata = SceneMetadata(
                description = "Mapped from Godot scene export manifest ($projectName): ${scene.path}",
                author = "godot-migrate",
                tags = listOf("godot", "imported"),
                custom = linkedMapOf(
                    "godot.scenePath" to scene.path,
                    "godot.status" to scene.status,
                    "godot.glb" to (scene.glb ?: ""),
                ).also { it.putAll(diagnosticsMetadata(scene)) },
            ),
            entities = entities,
        ).canonical()
    }
}
