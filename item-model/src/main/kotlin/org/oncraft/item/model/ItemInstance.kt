package org.oncraft.item.model

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.entity.model.Entity
import org.oncraft.entity.model.EntityType
import org.oncraft.entity.model.HasStats
import org.oncraft.entity.model.Typed

/**
 * Concrete instance of an item in inventory.
 *
 * Difference from ItemTemplate:
 * - templateId — which template was used
 * - count — how many in stack
 * - customStats — modifications on top of template (e.g., +2 damage)
 * - durability — current durability (if applicable)
 * - instanceId — unique id of instance (for equip, quests)
 */
data class ItemInstance @JsonCreator constructor(
    @JsonProperty("instanceId") override val id: String,
    @JsonProperty("templateId") val templateId: String,
    @JsonProperty("customName") val customName: String?,
    @JsonProperty("count") val count: Int,
    @JsonProperty("customStats") val customStats: Map<String, Int>,
    @JsonProperty("durability") val durability: Int?
) : Entity, Typed, HasStats {

    /**
     * name is NOT serialized. Fallback to templateId.
     * Later ItemResolver will replace with ItemTemplate.name.
     */
    @get:JsonIgnore
    override val name: String
        get() = customName ?: templateId

    override val type: EntityType = EntityType.ITEM

    /**
     * Final stats. Currently = customStats.
     * Later: merge with template.stats via ItemResolver.
     */
    @get:JsonIgnore
    override val stats: Map<String, Int>
        get() = customStats

    @get:JsonIgnore
    val isStackable: Boolean get() = count > 1

    /**
     * TD-22 Ф3a: это корпус, а не расходник.
     *
     * Корпуса — уникальные предметы: два `hull_mk1` в трюме должны лежать
     * раздельно, иначе снятие одного выглядит как «ничего не произошло»
     * (стак уменьшается с 2 до 1, а в списке всё та же строка).
     */
    @get:JsonIgnore
    val isHullTemplate: Boolean get() = templateId.startsWith(HULL_PREFIX)

    /**
     * Can this item stack with another?
     *
     * Stack possible if templateId matches and customStats are identical.
     *
     * Решение 2026-10-21: прочность (`durability`) тоже участвует — иначе
     * изношенный модуль слился бы с новым, и износ бы «вылечился».
     * `null` и «полный» считаются разными: у нового модуля прочность ещё не задана.
     */
    fun canStackWith(other: ItemInstance): Boolean =
        templateId == other.templateId &&
            customStats == other.customStats &&
            durability == other.durability &&
            // TD-22 Ф3a: корпус — уникальная вещь, а не расходник.
            // Два `hull_mk1` в трюме должны лежать раздельно, иначе снятие
            // одного выглядит как «ничего не произошло»: стак уменьшается
            // с 2 до 1, а в списке всё та же строка.
            // Корпуса между собой не стакаются, всё остальное — по общим правилам.
            !(isHullTemplate && other.isHullTemplate)

    /**
     * Create a copy with new count.
     */
    fun withCount(newCount: Int): ItemInstance {
        require(newCount > 0) { "count must be > 0, got $newCount" }
        return copy(count = newCount)
    }

    /**
     * Create a copy with reduced durability.
     */
    fun withDurability(newDurability: Int): ItemInstance {
        require(newDurability >= 0) { "durability must be >= 0" }
        return copy(durability = newDurability)
    }

    /** Сломано ли: прочность дошла до нуля. */
    @get:JsonIgnore
    val isBroken: Boolean get() = durability != null && durability <= 0

    /**
     * Применить износ.
     *
     * @param amount сколько прочности потеряно (>= 0)
     * @return предмет с уменьшенной прочностью; не ниже нуля
     */
    fun withWear(amount: Int): ItemInstance {
        require(amount >= 0) { "wear must be >= 0, got $amount" }
        if (amount == 0) return this
        val current = durability ?: return this
        return copy(durability = (current - amount).coerceAtLeast(0))
    }

    companion object {
        const val DEFAULT_MAX_STACK = 99

        /** Префикс `templateId` корпусов — `hull_mk1`, `hull_courier_mk1`. */
        const val HULL_PREFIX = "hull_"

        fun single(id: String, templateId: String): ItemInstance =
            ItemInstance(id, templateId, null, 1, emptyMap(), null)

        fun stack(id: String, templateId: String, count: Int): ItemInstance {
            require(count > 0) { "count must be > 0" }
            return ItemInstance(id, templateId, null, count, emptyMap(), null)
        }
    }
}
