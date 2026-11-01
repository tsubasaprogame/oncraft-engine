package org.oncraft.ui.desktop.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle

/**
 * Тема приложения: палитра, типографика и «бортовой монитор» в одном месте.
 *
 * ## Почему CompositionLocal, хотя в дизайн-доке было «параметром»
 *
 * Когда дошло до сигнатур, стало видно:
 * ```
 * ItemSlot(item, colors, typography, icon, price, isLocked, onClick)
 * ItemTooltip(item, colors, typography, anchor)
 * StatGrid(stats, colors, typography)
 * HologramIcon(type, colors, isHovered)
 * ```
 * Два лишних аргумента в каждом компоненте — это шум, который придётся
 * править при каждом новом компоненте. `Local` убирает его сейчас, а не
 * «на вырост».
 *
 * Фракционные темы здесь **не при чём**: цвет остаётся одним объектом,
 * смена — `OnCraftTheme(colors = OnCraftPalettes.Pirate)`.
 *
 * ## `staticCompositionLocalOf`, а не `compositionLocalOf`
 *
 * Тема меняется считанные разы за жизнь приложения. `static` не отслеживает
 * чтения и не инвалидирует подписчиков — чтение дешевле. Цена: при смене
 * темы перерисуется весь поддерево, что для редкого события приемлемо.
 *
 * ## Scanlines
 *
 * Эффект ЭЛТ-монитора висит на корневом `Box` и **отключается** флагом
 * [effects], чтобы UI-тесты сравнивали пиксели без лишнего шума и чтобы
 * у пользователя остался способ выключить, если помешает.
 */
val LocalAppColors = staticCompositionLocalOf { AppColors() }
val LocalAppTypography = staticCompositionLocalOf { AppTypography() }

/** Доступ к палитре внутри компонентов. */
val appColors: AppColors
    @Composable get() = LocalAppColors.current

/** Доступ к типографике внутри компонентов. */
val appTypography: AppTypography
    @Composable get() = LocalAppTypography.current

/**
 * @param effects включённые визуальные эффекты (scanlines, виньетка);
 *   в UI-тестах передаётся `false`
 */
@Composable
fun OnCraftTheme(
    colors: AppColors = OnCraftPalettes.Default,
    typography: AppTypography = AppTypography(),
    effects: Boolean = true,
    content: @Composable () -> Unit,
) {
    // Material-схема нужна, чтобы стандартные компоненты (TextField, скроллбар,
    // диалоги) не выпадали из палитры. Свои компоненты читают AppColors
    // напрямую — MaterialTheme лишь выравнивает дефолты.
    val material = darkColorScheme(
        background = colors.void,
        surface = colors.panel,
        surfaceVariant = colors.panelRaised,
        primary = colors.neon,
        onPrimary = colors.void,
        secondary = colors.amber,
        onSecondary = colors.void,
        onBackground = colors.textHi,
        onSurface = colors.textHi,
        onSurfaceVariant = colors.textMid,
        error = colors.danger,
        onError = colors.void,
        outline = colors.line,
        outlineVariant = colors.lineStrong,
    )

    val materialTypography = Typography(
        bodyLarge = TextStyle(fontFamily = typography.body),
        bodyMedium = TextStyle(fontFamily = typography.body),
        bodySmall = TextStyle(fontFamily = typography.body),
        titleLarge = TextStyle(fontFamily = typography.display),
    )

    CompositionLocalProvider(
        LocalAppColors provides colors,
        LocalAppTypography provides typography,
    ) {
        MaterialTheme(colorScheme = material, typography = materialTypography) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(colors.void)
                    .then(if (effects) Modifier.scanlines().vignette() else Modifier)
            ) {
                content()
            }
        }
    }
}
