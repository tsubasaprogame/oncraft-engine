package org.oncraft.scene.prefab

/**
 * Version of the authoring prefab format.
 *
 * Prefabs are **authoring inputs** and are versioned independently from both
 * `SceneDocument` and `GameSave`. They are never written into save slots and
 * are not a runtime state contract. A prefab is instantiated into a scene
 * document by [PrefabInstantiator] and from then on lives as ordinary
 * [org.oncraft.scene.model.SceneEntity] values.
 */
object ScenePrefabFormat {
    const val CURRENT_VERSION: Int = 1

    /** Conventional file name suffix used by [ScenePrefabService]. */
    const val FILE_SUFFIX: String = ".prefab.json"
}
