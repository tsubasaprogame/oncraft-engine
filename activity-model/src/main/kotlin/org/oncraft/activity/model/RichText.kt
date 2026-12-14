package org.oncraft.activity.model

/**
 * Семантический тип фрагмента rich-text для клиентов.
 *
 * В отличие от [FragmentKind] это транспортный контракт: [`wire`] попадает
 * в JSON/binary протокол, а клиент сам решает, каким цветом и начертанием
 * его рисовать. Отдельный `REPUTATION_NEGATIVE` нужен, чтобы клиент не
 * разбирал знак текста заново.
 */
enum class RichTextToken(val wire: String) {
    DEFAULT("default"),
    CREDITS("credits"),
    REPUTATION("reputation"),
    REPUTATION_NEGATIVE("reputation_negative"),
    STAT("stat"),
    FLAG("flag"),
    ITEM("item"),
    NAME("name"),
    DAY("day"),
    UNKNOWN("unknown"),
    ;

    companion object {
        /** Неизвестный токен от более нового сервера деградирует до обычного текста. */
        fun fromWire(value: String): RichTextToken =
            entries.firstOrNull { it.wire == value } ?: DEFAULT
    }
}

/** Один сегмент текста с одинаковым семантическим стилем. */
data class RichTextSegment(
    val text: String,
    val token: RichTextToken = RichTextToken.DEFAULT,
    val bold: Boolean = false,
)

/**
 * Готовый к показу текст с сохранённой подсветкой подстановок.
 *
 * [plain] всегда совпадает с [ResolvedText.plain]: старые клиенты и
 * fallback-поля получают тот же текст без стилей.
 */
data class RichText(
    val segments: List<RichTextSegment> = emptyList(),
) {
    val plain: String get() = segments.joinToString("") { it.text }

    /** Нужно ли вообще передавать rich-поле по сети. */
    val isPlainDefault: Boolean
        get() = segments.all { it.token == RichTextToken.DEFAULT && !it.bold }

    companion object {
        val EMPTY = RichText()

        fun plain(value: String): RichText =
            if (value.isEmpty()) EMPTY else RichText(listOf(RichTextSegment(value)))

        /** Перевести результат [PlaceholderResolver] в сегменты для протокола. */
        fun fromResolved(resolved: ResolvedText): RichText = RichText(
            resolved.fragments.mapNotNull { fragment ->
                if (fragment.text.isEmpty()) return@mapNotNull null
                val (token, bold) = when (fragment.kind) {
                    FragmentKind.PLAIN -> RichTextToken.DEFAULT to false
                    FragmentKind.CREDITS -> RichTextToken.CREDITS to true
                    FragmentKind.REPUTATION ->
                        if (fragment.text.startsWith("-")) {
                            RichTextToken.REPUTATION_NEGATIVE to true
                        } else {
                            RichTextToken.REPUTATION to true
                        }
                    FragmentKind.STAT -> RichTextToken.STAT to false
                    FragmentKind.FLAG -> RichTextToken.FLAG to false
                    FragmentKind.ITEM -> RichTextToken.ITEM to false
                    FragmentKind.NAME -> RichTextToken.NAME to true
                    FragmentKind.DAY -> RichTextToken.DAY to false
                    FragmentKind.UNKNOWN -> RichTextToken.UNKNOWN to false
                }
                RichTextSegment(fragment.text, token, bold)
            }.merged(),
        )

        private fun List<RichTextSegment>.merged(): List<RichTextSegment> {
            val result = mutableListOf<RichTextSegment>()
            for (segment in this) {
                val last = result.lastOrNull()
                if (last != null && last.token == segment.token && last.bold == segment.bold) {
                    result[result.lastIndex] = last.copy(text = last.text + segment.text)
                } else {
                    result += segment
                }
            }
            return result
        }
    }
}
