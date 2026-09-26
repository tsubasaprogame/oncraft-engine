package org.oncraft.blueprint.engine

import org.oncraft.core.asset.AssetRef

/**
 * Asset registry. Stores defaults: type -> assetPath.
 *
 * Registered from :app when loading content/blueprints/defaults (JSON files).
 * Resolve chain: custom -> standard -> default[type] -> error.
 *
 * Does not store asset data, only string path identifiers.
 */
class AssetRegistry {

    private val defaults = mutableMapOf<String, String>()

    fun register(type: String, asset: String) {
        require(type.isNotBlank()) { "asset type must not be blank" }
        require(asset.isNotBlank()) { "asset path must not be blank" }
        defaults[type] = asset
    }

    fun hasDefault(type: String): Boolean = defaults.containsKey(type)

    fun defaultFor(type: String): String? = defaults[type]

    /**
     * Resolve asset for given type using fallback chain.
     *
     * @throws IllegalStateException if no asset can be resolved
     */
    fun resolve(type: String, ref: AssetRef?): String {
        ref?.custom?.takeIf { it.isNotBlank() }?.let { return it }
        ref?.standard?.takeIf { it.isNotBlank() }?.let { return it }
        defaults[type]?.let { return it }
        error("No asset for type '$type' (custom/standard/default all missing)")
    }

    fun size(): Int = defaults.size

    fun clear() { defaults.clear() }

    /**
     * Резолвит asset path. Возвращает null если ничего не найдено —
     * НЕ бросает. Это для рендера celestial: null означает "рисуем fallback".
     *
     * @param ref AssetRef с custom/standard (может быть null)
     * @param types vararg типов для fallback chain
     *              (например "planet:HABITABLE", "planet", "celestial")
     */
    fun resolvePath(ref: AssetRef?, vararg types: String): String? {
        ref?.custom?.takeIf { it.isNotBlank() }?.let { return it }
        ref?.standard?.takeIf { it.isNotBlank() }?.let { return it }
        for (t in types) {
            defaults[t]?.let { return it }
        }
        return null
    }
}
