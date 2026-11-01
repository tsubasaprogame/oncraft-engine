package org.oncraft.social.model

/**
 * Уровень проблемы конфига social-системы.
 *
 * Отдельный тип, не переиспользует StatSeverity — модули
 * независимы, чтобы можно было вытащить один без другого.
 */
enum class SocialSeverity {
    WARNING,
    ERROR
}
