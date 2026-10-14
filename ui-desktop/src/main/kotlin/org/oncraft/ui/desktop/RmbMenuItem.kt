package org.oncraft.ui.desktop

/**
 * Пункт RMB-меню. Формат с явным enabled вместо Pair —
 * позволяет disabled-пункты и рендер серым.
 */
data class RmbMenuItem(
    val label: String,
    val enabled: Boolean = true,
    val action: () -> Unit,
)
