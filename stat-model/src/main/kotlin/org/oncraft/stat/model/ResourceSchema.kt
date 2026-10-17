package org.oncraft.stat.model

import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Схема ресурсов. Отделена от StatSchema семантически:
 * ресурсы не участвуют в агрегатах и не имеют порогов.
 *
 * Может быть пустой (resources = emptyList) — тогда квест
 * не использует ресурсы вообще.
 */
data class ResourceSchema(
    @JsonProperty("resources") val resources: List<ResourceSpec>
) {
    /** Найти spec ресурса. null — если нет. */
    fun findResource(id: StatId): ResourceSpec? =
        resources.firstOrNull { it.id == id }

    /** Ресурсы, видимые игроку с указанного дня, по displayOrder. */
    fun visibleFrom(day: Int): List<ResourceSpec> =
        resources
            .filter { it.visibleFromDay <= day }
            .sortedBy { it.displayOrder }
}
