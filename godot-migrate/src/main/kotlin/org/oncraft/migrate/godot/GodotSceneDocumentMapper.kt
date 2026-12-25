package org.oncraft.migrate.godot

import org.oncraft.scene.model.SceneDocument
import org.oncraft.scene.model.SceneEntity
import org.oncraft.scene.model.SceneFormat
import org.oncraft.scene.model.SceneIds
import org.oncraft.scene.model.SceneMetadata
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
                val components = linkedMapOf<String, org.oncraft.scene.model.SceneComponent>()
                val light = scene.lights.firstOrNull { it.path == partial }
                if (light != null) {
                    meta["godot.light.type"] = light.type
                    light.energy?.let { meta["godot.light.energy"] = it.toString() }
                    val props = linkedMapOf<String, org.oncraft.scene.model.ScenePropertyValue>(
                        "type" to org.oncraft.scene.model.ScenePropertyValue.string(light.type),
                    )
                    light.energy?.let { props["energy"] = org.oncraft.scene.model.ScenePropertyValue.float(it) }
                    light.range?.let { props["range"] = org.oncraft.scene.model.ScenePropertyValue.float(it) }
                    components["light"] = org.oncraft.scene.model.SceneComponent(properties = props)
                }
                val camera = scene.cameras.firstOrNull { it.path == partial }
                if (camera != null) {
                    meta["godot.camera"] = "true"
                    camera.fov?.let { meta["godot.camera.fov"] = it.toString() }
                    val props = linkedMapOf<String, org.oncraft.scene.model.ScenePropertyValue>()
                    camera.projection?.let { props["projection"] = org.oncraft.scene.model.ScenePropertyValue.string(it) }
                    camera.fov?.let { props["fov"] = org.oncraft.scene.model.ScenePropertyValue.float(it) }
                    camera.near?.let { props["near"] = org.oncraft.scene.model.ScenePropertyValue.float(it) }
                    camera.far?.let { props["far"] = org.oncraft.scene.model.ScenePropertyValue.float(it) }
                    components["camera"] = org.oncraft.scene.model.SceneComponent(properties = props)
                }
                val script = scene.scripts.firstOrNull { it.node == partial }
                if (script != null) meta["godot.script"] = script.path
                val collision = scene.collisionHints.firstOrNull { it.node == partial }
                if (collision != null) {
                    meta["godot.collision.shape"] = collision.shape
                    meta["godot.collision.disabled"] = collision.disabled.toString()
                }
                val assets = linkedMapOf<String, org.oncraft.core.asset.AssetRef>()
                if (index == 0 && !scene.glb.isNullOrBlank()) {
                    assets["model"] = org.oncraft.core.asset.AssetRef("model", scene.glb)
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
            entities += SceneEntity(
                id = docId,
                name = rootName,
                metadata = mapOf("godot.scene" to scene.path, "godot.status" to scene.status),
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
                ),
            ),
            entities = entities,
        ).canonical()
    }
}
