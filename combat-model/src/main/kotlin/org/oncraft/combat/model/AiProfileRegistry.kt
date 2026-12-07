package org.oncraft.combat.model

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result

/**
 * Реестр AI-профилей. Заполняется при загрузке (FileModuleSource в :app).
 *
 * Позволяет по ID фракции или ship ID получить профиль, определяющий
 * тактическое поведение ИИ-пилота.
 */
class AiProfileRegistry {

    private val profiles = mutableMapOf<String, AiProfile>()

    /**
     * Зарегистрировать профиль.
     */
    fun register(profile: AiProfile) {
        profiles[profile.id] = profile
    }

    /**
     * Получить профиль по ID. Возвращает null если не найден.
     */
    fun get(id: String): AiProfile? = profiles[id]

    /**
     * Получить профиль по ID. Result для согласованности с остальным реестром.
     */
    fun require(id: String): Result<AiProfile> =
        profiles[id]?.let { Result.Success(it) }
            ?: Result.Failure(
                OnCraftError.BlueprintNotFound("AiProfile not found: $id")
            )

    /**
     * Все профили.
     */
    fun all(): List<AiProfile> = profiles.values.toList()

    /**
     * Все ID профилей.
     */
    fun ids(): Set<String> = profiles.keys.toSet()

    /**
     * Количество профилей.
     */
    fun size(): Int = profiles.size

    /**
     * Очистить реестр (для тестов).
     */
    fun clear() { profiles.clear() }
}
