package org.oncraft.render.lwjgl

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

enum class UiTheme { DARK, LIGHT }

data class UiColor(val argb: Long) {
    val alpha: Float = ((argb ushr 24) and 0xFF) / 255f
    val red: Float = ((argb ushr 16) and 0xFF) / 255f
    val green: Float = ((argb ushr 8) and 0xFF) / 255f
    val blue: Float = (argb and 0xFF) / 255f

    fun relativeLuminance(): Double {
        val red = linear(red)
        val green = linear(green)
        val blue = linear(blue)
        return 0.2126 * red + 0.7152 * green + 0.0722 * blue
    }

    fun contrastRatio(other: UiColor): Double {
        val first = relativeLuminance()
        val second = other.relativeLuminance()
        return (max(first, second) + 0.05) / (min(first, second) + 0.05)
    }

    private fun linear(channel: Float): Double {
        val value = channel.toDouble()
        return if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
    }
}

data class UiPalette(
    val window: UiColor,
    val panel: UiColor,
    val panelRaised: UiColor,
    val choice: UiColor,
    val choiceHover: UiColor,
    val border: UiColor,
    val text: UiColor,
    val textSecondary: UiColor,
    val accent: UiColor,
    val danger: UiColor,
) {
    val focus: UiColor
        get() = accent

    companion object {
        val DARK = UiPalette(
            window = UiColor(0xFF080D14),
            panel = UiColor(0xFF101923),
            panelRaised = UiColor(0xFF182633),
            choice = UiColor(0xFF14232E),
            choiceHover = UiColor(0xFF203B47),
            border = UiColor(0xFF304554),
            text = UiColor(0xFFE2E9EE),
            textSecondary = UiColor(0xFFA1B0BA),
            accent = UiColor(0xFF48C4D6),
            danger = UiColor(0xFFE06C75),
        )

        val LIGHT = UiPalette(
            window = UiColor(0xFFD9DEDF),
            panel = UiColor(0xFFF5F2EA),
            panelRaised = UiColor(0xFFE4EBEA),
            choice = UiColor(0xFFE8EEEC),
            choiceHover = UiColor(0xFFD1E3E2),
            border = UiColor(0xFFA7B5B7),
            text = UiColor(0xFF1B292E),
            textSecondary = UiColor(0xFF53656A),
            accent = UiColor(0xFF006F7B),
            danger = UiColor(0xFFA93F4B),
        )

        fun forTheme(theme: UiTheme): UiPalette = when (theme) {
            UiTheme.DARK -> DARK
            UiTheme.LIGHT -> LIGHT
        }
    }
}
