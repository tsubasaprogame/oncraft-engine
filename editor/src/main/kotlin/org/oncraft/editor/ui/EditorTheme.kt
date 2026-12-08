package org.oncraft.editor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * B8-derived dark palette for the engine editor.
 *
 * The editor is a separate tool, not a game screen: it keeps the B8 colour
 * language (deep blue-black panels, steel lines, one cool accent) without
 * copying B8 layout or components. B8 itself is untouched.
 */
@Immutable
data class EditorColors(
    val bg: Color = Color(0xFF0B1118),
    val panel: Color = Color(0xFF101923),
    val panel2: Color = Color(0xFF142231),
    val panel3: Color = Color(0xFF0C151E),
    val ink: Color = Color(0xFFEAF2F8),
    val muted: Color = Color(0xFF8C9CAE),
    val faint: Color = Color(0xFF5D6C7C),
    val line: Color = Color(0x22D5E8F5),
    val lineSoft: Color = Color(0x0FD5E8F5),
    val accent: Color = Color(0xFF5DA9E9),
    val accent2: Color = Color(0xFF8CC7F5),
    val accentSoft: Color = Color(0x1F5DA9E9),
    val warn: Color = Color(0xFFD9B36A),
    val danger: Color = Color(0xFFE87878),
    val ok: Color = Color(0xFF7FC98B),
)

val LocalEditorColors = staticCompositionLocalOf { EditorColors() }

val editorColors: EditorColors
    @Composable get() = LocalEditorColors.current

@Composable
fun EditorTheme(content: @Composable () -> Unit) {
    val colors = EditorColors()
    val material = darkColorScheme(
        background = colors.bg,
        surface = colors.panel,
        surfaceVariant = colors.panel2,
        primary = colors.accent,
        onPrimary = colors.bg,
        secondary = colors.warn,
        onSecondary = colors.bg,
        onBackground = colors.ink,
        onSurface = colors.ink,
        onSurfaceVariant = colors.muted,
        error = colors.danger,
        onError = colors.bg,
        outline = colors.line,
        outlineVariant = colors.lineSoft,
    )
    val typography = Typography(
        bodyLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 12.sp),
        bodyMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 12.sp),
        bodySmall = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 10.sp),
        labelSmall = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 9.sp),
        titleLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 14.sp),
    )
    CompositionLocalProvider(LocalEditorColors provides colors) {
        MaterialTheme(colorScheme = material, typography = typography) {
            Box(Modifier.fillMaxSize().background(colors.bg)) {
                content()
            }
        }
    }
}
