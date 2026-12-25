package org.oncraft.migrate.godot

import org.oncraft.scene.model.SceneDocument
import org.oncraft.scene.model.SceneEntity
import org.oncraft.scene.model.SceneFormat
import org.oncraft.scene.model.SceneIds
import org.oncraft.scene.model.SceneMetadata

/**
 * Minimal mapper from a Godot scene export manifest to an OnCraft SceneDocument.
 *
 * This is intentionally conservative: the Godot export manifest currently carries
 * node paths/types and light/camera/script metadata, but not full transforms.
 * The mapper preserves the source hierarchy and metadata so the scene can be
 * reviewed/extended in editor tooling; it does not claim lossless gameplay import.
 */
object GodotSceneDocumentMapper {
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
                val light = scene.lights.firstOrNull { it.path == partial }
                if (light != null) {
                    meta["godot.light.type"] = light.type
                    light.energy?.let { meta["godot.light.energy"] = it.toString() }
                }
                val camera = scene.cameras.firstOrNull { it.path == partial }
                if (camera != null) {
                    meta["godot.camera"] = "true"
                    camera.fov?.let { meta["godot.camera.fov"] = it.toString() }
                }
                val script = scene.scripts.firstOrNull { it.node == partial }
                if (script != null) meta["godot.script"] = script.path
                val collision = scene.collisionHints.firstOrNull { it.node == partial }
                if (collision != null) {
                    meta["godot.collision.shape"] = collision.shape
                    meta["godot.collision.disabled"] = collision.disabled.toString()
                }
                entities += SceneEntity(
                    id = created,
                    name = segment,
                    parentId = if (index == 0) null else currentParent,
                    order = index,
                    metadata = meta,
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
