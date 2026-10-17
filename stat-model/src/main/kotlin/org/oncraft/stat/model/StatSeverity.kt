package org.oncraft.stat.model

/**
 * Уровень проблемы конфига.
 *
 * WARNING — конфиг деградирует, но работает.
 * ERROR   — конфиг не может быть использован как есть,
 *           но движок не падает: вызывающий решает.
 */
enum class StatSeverity {
    WARNING,
    ERROR
}
