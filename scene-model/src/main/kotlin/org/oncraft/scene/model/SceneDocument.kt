package org.oncraft.scene.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Versioned authoring scene document.
 *
 * This is an **input asset** for the editor, not runtime game state. It is not
 * a `GameSave`, is not stored in save slots and is never mutated by the game
 * loop. See `docs/SCENE_FORMAT.md`.
 */
data class SceneDocument @JsonCreator constructor(
    /** Format version of this document; see [SceneFormat]. */
    @JsonProperty("version") val version: Int = SceneFormat.CURRENT_VERSION,
    @JsonProperty("id") val id: String,
    @JsonProperty("name") val name: String = "",
    @JsonProperty("metadata") val metadata: SceneMetadata = SceneMetadata(),
    @JsonProperty("entities") val entities: List<SceneEntity> = emptyList(),
) {
    fun entity(id: String): SceneEntity? = entities.firstOrNull { it.id == id }

    fun childrenOf(parentId: String?): List<SceneEntity> = entities
        .asSequence()
        .filter { it.parentId == parentId }
        .sortedWith(SIBLING_ORDER)
        .toList()

    fun rootEntities(): List<SceneEntity> = childrenOf(null)

    /**
     * Return a canonical copy: component/property/asset/metadata maps are keyed
     * in natural order and entities are ordered by `(parentId, order, id)`.
     *
     * Two documents that differ only in JSON object insertion order or entity
     * array order produce the same canonical form and therefore the same
     * serialized text. Calling this repeatedly is a no-op.
     */
    fun canonical(): SceneDocument = copy(
        metadata = metadata.copy(custom = metadata.custom.toSortedMap()),
        entities = entities.map { entity ->
            entity.copy(
                components = entity.components.toSortedMap().mapValues { (_, component) ->
                    component.copy(properties = component.properties.toSortedMap())
                },
                assets = entity.assets.toSortedMap(),
                metadata = entity.metadata.toSortedMap(),
            )
        }.sortedWith(ENTITY_ORDER),
    )

    companion object {
        val SIBLING_ORDER: Comparator<SceneEntity> =
            compareBy<SceneEntity>({ it.order }, { it.id })

        /**
         * Full document order groups siblings under their parent id. It is a
         * deterministic serialization order, not a tree traversal order; the
         * editor builds the tree from [childrenOf].
         */
        val ENTITY_ORDER: Comparator<SceneEntity> =
            compareBy<SceneEntity>({ it.parentId ?: "" }, { it.order }, { it.id })
    }
}

/**
 * Deterministic id helpers.
 *
 * Ids are authored, not generated at runtime. When the editor creates a new
 * node it uses [deterministic] so the same name and sibling index always map to
 * the same id across sessions and machines (no hashes, no `Random`).
 */
object SceneIds {
    fun slug(raw: String): String {
        val builder = StringBuilder()
        var pendingSeparator = false
        raw.trim().lowercase(java.util.Locale.ROOT).forEach { character ->
            if (character.isLetterOrDigit()) {
                if (pendingSeparator && builder.isNotEmpty()) builder.append('-')
                builder.append(character)
                pendingSeparator = false
            } else {
                pendingSeparator = true
            }
        }
        return builder.toString().ifEmpty { "entity" }
    }

    fun deterministic(name: String, ordinal: Int = 0, parentId: String? = null): String {
        require(ordinal >= 0) { "ordinal must not be negative" }
        val base = slug(name) + if (ordinal > 0) "-$ordinal" else ""
        if (parentId.isNullOrBlank()) return base
        return "${parentId.trimEnd('/')}/$base"
    }
}
