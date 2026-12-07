package org.oncraft.template.model

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result

/**
 * Реестр шаблонов. Заполняется при загрузке (TemplateSource в :app).
 * Поиск по id + фильтрация по типу.
 */
class TemplateRegistry {
    private val templates = mutableMapOf<String, Template>()

    fun register(template: Template) {
        templates[template.id] = template
    }

    fun get(id: String): Template? = templates[id]

    fun require(id: String): Result<Template> =
        templates[id]?.let { Result.Success(it) }
            ?: Result.Failure(OnCraftError.TemplateNotFound("Template not found: $id"))

    fun all(): List<Template> = templates.values.toList()

    @Suppress("UNCHECKED_CAST")
    fun <T : Template> byTypeOf(cls: Class<T>): List<T> =
        templates.values.filterIsInstance(cls) as List<T>

    fun size(): Int = templates.size

    fun clear() { templates.clear() }
}
