package org.oncraft.stat.model

/**
 * Проблема конфига. Не исключение — данные.
 *
 * Используется в StatConfig.validate(). Вышестоящие слои
 * (:content-validator) оборачивают в свой формат при необходимости.
 */
data class StatIssue(
    val message: String,
    val severity: StatSeverity
)
