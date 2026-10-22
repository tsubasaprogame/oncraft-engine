package org.oncraft.inventory.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.item.model.ItemInstance

/**
 * Inventory — immutable container for ItemInstance.
 *
 * Every mutation returns a NEW Inventory.
 * Stores Map<instanceId, ItemInstance> for O(1) lookup.
 */
data class Inventory @JsonCreator constructor(
    @JsonProperty("slots") val slots: Map<String, ItemInstance> = emptyMap()
) {

    @get:JsonIgnore
    val size: Int get() = slots.size

    @get:JsonIgnore
    val isEmpty: Boolean get() = slots.isEmpty()

    @get:JsonIgnore
    val isNotEmpty: Boolean get() = slots.isNotEmpty()

    fun all(): List<ItemInstance> = slots.values.toList()

    fun find(instanceId: String): ItemInstance? = slots[instanceId]

    fun findByTemplate(templateId: String): List<ItemInstance> =
        slots.values.filter { it.templateId == templateId }

    /**
     * Уменьшить прочность инстанса (износ модуля).
     *
     * Вызывается только для модулей, **стоящих в слотах корабля**: модуль
     * в трюме не под напряжением и не изнашивается. Прочность не уходит ниже
     * нуля; нулевая означает поломку (`LoadoutRules.isBroken`).
     *
     * @return новый Inventory; если инстанс не найден — без изменений
     */
    fun wear(instanceId: String, amount: Int): Inventory {
        if (amount <= 0) return this
        val item = slots[instanceId] ?: return this
        val current = item.durability ?: return this
        val updated = item.copy(durability = (current - amount).coerceAtLeast(0))
        return copy(slots = slots + (instanceId to updated))
    }

    fun totalCount(templateId: String): Int =
        slots.values.filter { it.templateId == templateId }.sumOf { it.count }

    /**
     * Add an item. If a compatible stack exists — increase its count.
     * Otherwise — add a new slot.
     */
    fun add(item: ItemInstance): Inventory {
        require(item.count > 0) { "count must be > 0" }

        val compatible = slots.values.find { it.canStackWith(item) }

        return if (compatible != null) {
            val merged = compatible.copy(count = compatible.count + item.count)
            copy(slots = slots + (compatible.id to merged))
        } else {
            copy(slots = slots + (item.id to item))
        }
    }

    /**
     * Remove an item by instanceId entirely.
     */
    fun remove(instanceId: String): Inventory {
        if (!slots.containsKey(instanceId)) return this
        return copy(slots = slots - instanceId)
    }

    /**
     * Remove count units by templateId. Decreases count of existing stacks.
     * If a stack reaches 0 — the slot is removed.
     */
    fun removeByTemplate(templateId: String, count: Int): Inventory {
        require(count > 0) { "count must be > 0" }

        if (totalCount(templateId) < count) {
            throw IllegalArgumentException(
                "Not enough items: have ${totalCount(templateId)}, need $count"
            )
        }

        var remaining = count
        val newSlots = slots.toMutableMap()

        val matching = newSlots.values
            .filter { it.templateId == templateId }
            .sortedBy { it.id }

        for (stack in matching) {
            if (remaining <= 0) break
            if (stack.count <= remaining) {
                newSlots.remove(stack.id)
                remaining -= stack.count
            } else {
                newSlots[stack.id] = stack.copy(count = stack.count - remaining)
                remaining = 0
            }
        }

        return copy(slots = newSlots)
    }

    /**
     * Decrease count of a specific instance. If it becomes 0 — slot is removed.
     */
    fun reduceInstance(instanceId: String, count: Int): Inventory {
        require(count > 0) { "count must be > 0" }
        val item = slots[instanceId] ?: return this
        if (item.count < count) {
            throw IllegalArgumentException(
                "Not enough in stack: have ${item.count}, need $count"
            )
        }
        return if (item.count == count) {
            copy(slots = slots - instanceId)
        } else {
            copy(slots = slots + (instanceId to item.copy(count = item.count - count)))
        }
    }

    fun clear(): Inventory = copy(slots = emptyMap())

    companion object {
        val EMPTY = Inventory(emptyMap())
    }
}
