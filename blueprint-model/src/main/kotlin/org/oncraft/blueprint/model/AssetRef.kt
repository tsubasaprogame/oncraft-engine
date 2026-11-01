package org.oncraft.blueprint.model

/**
 * Перенесено в :core → org.oncraft.core.asset.AssetRef.
 * Typealias оставлен для обратной совместимости импортов в blueprint-модулях.
 */
@Deprecated(
    message = "Moved to org.oncraft.core.asset.AssetRef",
    replaceWith = ReplaceWith(
        "AssetRef",
        "org.oncraft.core.asset.AssetRef"
    )
)
typealias AssetRef = org.oncraft.core.asset.AssetRef