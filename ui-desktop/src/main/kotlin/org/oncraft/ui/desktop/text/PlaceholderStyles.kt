package org.oncraft.ui.desktop.text

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import org.oncraft.activity.model.FragmentKind
import org.oncraft.activity.model.ResolvedFragment
import org.oncraft.activity.model.ResolvedText

/**
 * ACTIVITY Фаза 6: цвета подсветки подставленных значений.
 *
 * ## Почему таблица, а не цвета в JSON
 *
 * Цвет — это оформление, а не данные квеста. Если держать его в JSON,
 * смена палитры потребует правки двадцати файлов, а LLM начнёт придумывать
 * свои оттенки в каждом шаге. Таблица живёт в одном месте рядом с темой.
 *
 * ## Почему `FragmentKind`, а не тип плейсхолдера
 *
 * Резолвер уже свёл `{rep:...}` и `{stat:...}` к типам значений. UI не должен
 * повторно разбирать строку — он красит по типу фрагмента.
 */
object PlaceholderStyles {

    /** Цвета по умолчанию для терминальной темы. */
    private val defaults: Map<FragmentKind, Color> = mapOf(
        // Деньги — золотым: то, что игрок считает.
        FragmentKind.CREDITS to Color(0xFFFFC24D),
        // Репутация — по знаку: положительная спокойная, отрицательная тревожная.
        FragmentKind.REPUTATION to Color(0xFF8CE27A),
        FragmentKind.STAT to Color(0xFF3FD8FF),
        FragmentKind.FLAG to Color(0xFFB0BEC5),
        FragmentKind.ITEM to Color(0xFFC792EA),
        FragmentKind.NAME to Color(0xFF3FD8FF),
        FragmentKind.DAY to Color(0xFFB0BEC5),
        // Неизвестный — красным: ошибка контента должна бросаться в глаза
        // и разработчику, и тестировщику.
        FragmentKind.UNKNOWN to Color(0xFFFF6E6E),
    )

    /**
     * Стиль для фрагмента.
     *
     * Обычный текст получает `null`: его красит внешний `Text`, иначе
     * пришлось бы дублировать цвет сцены в каждом фрагменте.
     */
    fun styleFor(fragment: ResolvedFragment, base: Color): SpanStyle? = when (fragment.kind) {
        FragmentKind.PLAIN -> null
        FragmentKind.REPUTATION -> {
            val negative = fragment.text.startsWith("-")
            SpanStyle(
                color = if (negative) Color(0xFFFF6E6E) else defaults.getValue(FragmentKind.REPUTATION),
                fontWeight = FontWeight.Bold,
            )
        }
        FragmentKind.CREDITS, FragmentKind.NAME ->
            SpanStyle(color = defaults.getValue(fragment.kind), fontWeight = FontWeight.Bold)
        else -> SpanStyle(color = defaults.getValue(fragment.kind))
    }

    /** Цвет по типу — для тестов и для случаев без `SpanStyle`. */
    fun colorFor(kind: FragmentKind): Color? = defaults[kind]
}

/**
 * ACTIVITY Фаза 6: сколько символов нужно напечатать в [resolved],
 * чтобы покрыть первые [count] символов **плоского** текста.
 *
 * Нужно `TypewriterText`: он печатает посимвольно, но стили живут
 * на диапазонах `AnnotatedString`. Печатать надо по исходному тексту,
 * а не по отрендеренному, иначе счётчик собьётся на границе фрагмента.
 *
 * Возвращает текст, видимый при [count] напечатанных символах.
 */
fun ResolvedText.visibleUpTo(count: Int): String {
    if (count <= 0) return ""
    val total = plain.length
    if (count >= total) return plain
    return plain.substring(0, count)
}
