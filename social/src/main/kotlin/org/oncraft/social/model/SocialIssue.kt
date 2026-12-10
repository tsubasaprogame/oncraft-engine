package org.oncraft.social.model

/**
 * Проблема конфига social-системы. Не исключение — данные.
 *
 * Используется в SocialConfig.validate().
 * Вышестоящие слои оборачивают в ValidationIssue при необходимости.
 */
data class SocialIssue(
    val message: String,
    val severity: SocialSeverity
)
