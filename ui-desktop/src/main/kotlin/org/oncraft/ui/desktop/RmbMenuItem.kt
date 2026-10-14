package org.oncraft.ui.desktop

/**
 * Пункт RMB-меню. Формат с явным enabled вместо Pair —
 * позволяет disabled-пункты и рендер серым.
 */
data class RmbMenuItem(
    val label: String,
    val enabled: Boolean = true,
    val action: () -> Unit,
    /** TD-22a-ui-fix: причина disabled — показывается в скобках после label. null = обычный. */
    val disabledReason: String? = null,
)
