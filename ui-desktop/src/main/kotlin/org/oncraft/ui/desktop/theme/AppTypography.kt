package org.oncraft.ui.desktop.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.sp

/**
 * Типографика (docs/UI-DESIGN-MARKET.md §1.2).
 *
 * ## Шрифты
 *
 * Сейчас — системные: файлов в репозитории нет. Когда появятся, меняется
 * **только этот файл**, экраны не трогаются.
 *
 * TODO(ui): положить в `ui-desktop/src/main/resources/font/` и раскомментировать:
 *  - `rajdhani_medium.ttf`  → `body`
 *  - `orbitron_semibold.ttf` → `display`
 *  - `rajdhani_regular.ttf`  → резерв для мелкого текста
 *
 * Подключение (после добавления файлов):
 * ```
 * import androidx.compose.ui.text.platform.Font
 * val body = FontFamily(Font("font/rajdhani_medium.ttf", FontWeight.Medium))
 * ```
 *
 * ## Почему не `FontFamily.Monospace`
 *
 * На Desktop моноширинный — это Courier, «печатная машинка». В Sci-Fi он
 * выглядит как чужая вставка. Моноширинность цифр решается **не семейством**,
 * а OpenType-фичей `tnum` на основном шрифте: цифры становятся одинаковой
 * ширины, буквы остаются узкими. См. [tabular].
 */
@Immutable
data class AppTypography(
    /** Заголовки. TODO(ui): Canada 1500 Bold. */
    val display: FontFamily = FontFamily.SansSerif,
    /** Основной текст. TODO(ui): Canada 1500 Regular. */
    val body: FontFamily = FontFamily.SansSerif,
) {

    /**
     * Числа для таблиц и цен.
     *
     * `tnum` включает моноширинные цифры внутри обычного шрифта: цена
     * 1099 → 99 не сдвигает соседние элементы. Без этого колонка «пляшет»
     * при каждой смене разряда, а в магазине это видно постоянно.
     *
     * Заглушка: у системного шрифта `tnum` может отсутствовать — тогда
     * поведение обычное, ничего не ломается.
     */
    val tabular: TextStyle = TextStyle(
        fontFamily = body,
        fontFeatureSettings = "tnum",
    )

    // --- Размеры (дизайн-док §1.2) ---

    /** Заголовок экрана. */
    val screenTitle: TextStyle = TextStyle(
        fontFamily = display, fontSize = 22.sp, fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.5.sp, lineHeightStyle = LineHeight,
    )

    /** Название секции. */
    val sectionTitle: TextStyle = TextStyle(
        fontFamily = display, fontSize = 15.sp, fontWeight = FontWeight.Medium,
        letterSpacing = 1.0.sp, lineHeightStyle = LineHeight,
    )

    /** Название предмета в карточке. */
    val itemName: TextStyle = TextStyle(
        fontFamily = body, fontSize = 13.sp, fontWeight = FontWeight.Medium,
        letterSpacing = 0.5.sp, lineHeightStyle = LineHeight,
    )

    /** Значение стата. */
    val statValue: TextStyle = TextStyle(
        fontFamily = body, fontSize = 12.sp, fontWeight = FontWeight.Normal,
        letterSpacing = 0.3.sp, fontFeatureSettings = "tnum",
        lineHeightStyle = LineHeight,
    )

    /** Подпись стата, тип предмета. */
    val caption: TextStyle = TextStyle(
        fontFamily = body, fontSize = 11.sp, fontWeight = FontWeight.Normal,
        letterSpacing = 0.5.sp, lineHeightStyle = LineHeight,
    )

    /** Служебный мелкий текст. */
    val micro: TextStyle = TextStyle(
        fontFamily = body, fontSize = 10.sp, fontWeight = FontWeight.Normal,
        letterSpacing = 0.3.sp, lineHeightStyle = LineHeight,
    )

    /** Многострочное описание — воздух для читаемости. */
    val description: TextStyle = TextStyle(
        fontFamily = body, fontSize = 12.sp, fontWeight = FontWeight.Normal,
        letterSpacing = 0.2.sp, lineHeight = 18.sp, lineHeightStyle = LineHeight,
    )

    companion object {
        /**
         * Выравнивание строк: без него Compose обрезает выносные элементы
         * шрифта, и текст выглядит «поджатым».
         */
        private val LineHeight = LineHeightStyle(
            alignment = LineHeightStyle.Alignment.Center,
            trim = LineHeightStyle.Trim.None,
        )
    }
}
