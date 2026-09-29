package org.oncraft.validator

/**
 * TD-6c: фильтр дубликатов по id.
 *
 * Возвращает только уникальные элементы, сохраняя порядок.
 * Дубликаты логируются в stderr с лимитом (top-N + "... and M more").
 *
 * Используется в RegistrySlices для всех реестров и в FileQuestSource
 * для .qm/.qmm-контента.
 */
fun <T> filterDuplicates(
    items: List<T>,
    idExtractor: (T) -> String,
    typeName: String,
    limit: Int = 20,
): List<T> {
    val seen = LinkedHashSet<String>()
    val dupes = mutableListOf<String>()
    val result = mutableListOf<T>()
    for (item in items) {
        val id = idExtractor(item)
        if (!seen.add(id)) {
            dupes += id
        } else {
            result += item
        }
    }
    if (dupes.isNotEmpty()) {
        dupes.take(limit).forEach { id ->
            System.err.println("Warning: duplicate $typeName id '$id' — skipped")
        }
        if (dupes.size > limit) {
            System.err.println(
                "Warning: ... and ${dupes.size - limit} more duplicates in $typeName"
            )
        }
    }
    return result
}
