package org.oncraft.editor.data

import org.oncraft.scene.prefab.ScenePrefab
import org.oncraft.scene.prefab.ScenePrefabService

/**
 * Loads the prefabs bundled with the editor.
 *
 * Resources are listed explicitly instead of scanning the classpath directory:
 * directory listing is not reliable inside a packaged jar. A broken bundled
 * prefab does not crash the editor; it is reported in [PrefabLibrary.errors]
 * and the remaining prefabs stay usable.
 */
object BundledPrefabs {

    val RESOURCES: List<String> = listOf(
        "prefabs/wayfarer-outpost.prefab.json",
    )

    data class PrefabLibrary(
        val prefabs: List<ScenePrefab> = emptyList(),
        val errors: List<String> = emptyList(),
    )

    fun load(service: ScenePrefabService = ScenePrefabService()): PrefabLibrary {
        val prefabs = mutableListOf<ScenePrefab>()
        val errors = mutableListOf<String>()
        RESOURCES.forEach { resource ->
            val text = readResource(resource)
            if (text == null) {
                errors += "bundled prefab missing: $resource"
                return@forEach
            }
            when (val result = service.decode(text)) {
                is org.oncraft.core.errors.Result.Success -> prefabs += result.value
                is org.oncraft.core.errors.Result.Failure ->
                    errors += "$resource: ${result.error.message}"
            }
        }
        return PrefabLibrary(
            prefabs = prefabs.sortedBy { it.id },
            errors = errors,
        )
    }

    private fun readResource(resource: String): String? {
        val stream = BundledPrefabs::class.java.getResourceAsStream("/$resource")
            ?: return null
        return stream.use { it.reader(Charsets.UTF_8).readText() }
    }
}
