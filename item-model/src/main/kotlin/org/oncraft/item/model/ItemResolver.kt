package org.oncraft.item.model

import org.oncraft.template.model.ItemTemplate
import org.oncraft.template.model.TemplateRegistry

/**
 * Resolves ItemInstance → ItemTemplate for display and stats.
 *
 * Keeps the model (ItemInstance, unaware of templates)
 * separate from the presentation layer (ItemResolver, knows TemplateRegistry).
 */
class ItemResolver(
    private val templates: TemplateRegistry
) {

    fun template(item: ItemInstance): ItemTemplate? =
        templates.get(item.templateId) as? ItemTemplate

    /**
     * Display name.
     * Priority: customName → template.name → templateId.
     */
    fun displayName(item: ItemInstance): String =
        item.customName
            ?: template(item)?.name
            ?: item.templateId

    /**
     * Final stats: template.stats + item.customStats.
     * customStats OVERRIDE template.stats.
     */
    fun mergedStats(item: ItemInstance): Map<String, Int> {
        val base = template(item)?.stats ?: emptyMap()
        return base + item.customStats
    }

    fun description(item: ItemInstance): String =
        template(item)?.description ?: ""

    fun value(item: ItemInstance): Long =
        template(item)?.value ?: 0L
}
