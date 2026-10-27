package org.oncraft.ui.desktop.text

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import org.oncraft.activity.model.PlaceholderContext
import org.oncraft.activity.model.PlaceholderResolver
import org.oncraft.activity.model.ResolvedText

/**
 * ACTIVITY Фаза 6: превращение текста шага в `AnnotatedString` с подсветкой.
 *
 * ## Почему резолв здесь, а не при загрузке контента
 *
 * Текст обязан быть актуальным: «350 кредитов» должно стать «250», когда
 * игрок потратит 100. Поэтому функция вызывается на каждый показ, а не
 * один раз при создании шага.
 *
 * Детерминизм сохраняется: состояние детерминировано (`CommandLog`),
 * значит одинаковое состояние даёт одинаковый текст и реплей совпадает.
 *
 * ## Почему `AnnotatedString`, а не готовая строка с разметкой
 *
 * `TypewriterText` печатает посимвольно. Если заранее склеить текст в строку
 * с разметкой, стили придётся восстанавливать разбором — хрупко и медленно
 * на каждом кадре. `AnnotatedString` хранит стили диапазонами, и печать
 * просто режет его по длине.
 */
object PlaceholderRenderer {

    /**
     * Разобрать [template] и собрать размеченный текст.
     *
     * @param template исходный текст шага с плейсхолдерами
     * @param ctx источник значений (кредиты, репутация, флаги, …)
     * @param base цвет обычного текста — нужен только для фона стилей
     */
    fun render(
        template: String,
        ctx: PlaceholderContext,
        base: Color = Color.Unspecified,
    ): AnnotatedString = buildAnnotated(PlaceholderResolver.resolve(template, ctx), base)

    /** Собрать `AnnotatedString` из уже разобранного результата. */
    fun buildAnnotated(resolved: ResolvedText, base: Color = Color.Unspecified): AnnotatedString =
        buildAnnotatedString {
            var offset = 0
            for (fragment in resolved.fragments) {
                val start = offset
                append(fragment.text)
                offset += fragment.text.length
                PlaceholderStyles.styleFor(fragment, base)?.let { style: SpanStyle ->
                    addStyle(style, start, offset)
                }
            }
        }
}
