package org.oncraft.scene.model

/**
 * Version of the authoring scene document format.
 *
 * This is intentionally **not** the `SaveFormat` of `:save-model`: a scene
 * document is an input asset authored in the editor, while a `GameSave` is
 * mutable runtime state owned by the domain. The two formats are versioned
 * independently and must not be migrated into each other.
 */
object SceneFormat {
    const val CURRENT_VERSION: Int = 1

    /** Conventional file name suffix used by [SceneDocumentService]. */
    const val FILE_SUFFIX: String = ".scene.json"
}
