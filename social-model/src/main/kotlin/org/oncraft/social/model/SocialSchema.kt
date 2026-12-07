package org.oncraft.social.model

import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Набор социальных действий одного квеста или игры.
 *
 * Один schema — много квестов через SocialConfig.
 *
 * Действия уникальны по id (проверяется в SocialConfig.validate).
 */
data class SocialSchema(
    @JsonProperty("actions") val actions: List<SocialActionSpec>
) {
    /** Найти действие по id. null — если нет. */
    fun findAction(id: SocialActionId): SocialActionSpec? =
        actions.firstOrNull { it.id == id }

    /** Все действия, отсортированные по displayOrder. */
    fun ordered(): List<SocialActionSpec> =
        actions.sortedBy { it.displayOrder }

    /** Действия, требующие цель (для UI-фильтра). */
    fun targetRequired(): List<SocialActionSpec> =
        ordered().filter { it.requiresTarget }

    /** Действия без цели (silent, наблюдение). */
    fun targetFree(): List<SocialActionSpec> =
        ordered().filter { !it.requiresTarget }

    /** Найти действие по specialRole. null — если нет. */
    fun findBySpecialRole(role: String): SocialActionSpec? =
        actions.firstOrNull { it.specialRole == role }
}
