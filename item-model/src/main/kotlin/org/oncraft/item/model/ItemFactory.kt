package org.oncraft.item.model

import java.util.UUID

/**
 * Factory for ItemInstance. Generates instanceId.
 * Later: create from ItemTemplate via TemplateRegistry.
 */
object ItemFactory {
    fun newInstanceId(): String = UUID.randomUUID().toString()

    fun create(
        templateId: String,
        customName: String? = null,
        count: Int = 1
    ): ItemInstance = ItemInstance(
        id = newInstanceId(),
        templateId = templateId,
        customName = customName,
        count = count,
        customStats = emptyMap(),
        durability = null
    )
}
