package org.oncraft.activity.model

/**
 * ACTIVITY Фаза 6: подстановка значений состояния в текст шага.
 *
 * ## Главное правило: резолв при рендере, не при генерации
 *
 * Если подставить значения в момент создания шага, текст замрётся:
 * «350 кредитов» не изменится, когда игрок потратит 100. Резолв обязан
 * происходить каждый раз, когда текст показывается, — на текущем
 * состоянии.
 *
 * Детерминизм при этом сохраняется: `state` детерминирован (это
 * обеспечивает `CommandLog`), значит одинаковый state даёт одинаковый
 * текст, и реплей совпадает.
 *
 * ## Синтаксис
 *
 * ```
 * {credits}              деньги игрока
 * {stat:burnout}         числовой стат квеста
 * {rep:pirates}          репутация с фракцией, со знаком
 * {flag:tutorial_done}   да / нет
 * {item:red_card}        есть / нет
 * {name:npc:sidorov}     имя NPC
 * {name:faction:pirates} имя фракции
 * {day}                  день квеста
 * ```
 *
 * Незакрытая или неизвестная конструкция **не исчезает**: она остаётся
 * в тексте как есть и попадает в [ResolvedText.unknown]. Молчаливая
 * замена на пустую строку скрыла бы ошибку контента от игрока и от
 * валидатора одновременно.
 */
object PlaceholderResolver {

    /** Символы, ограничивающие плейсхолдер. */
    private const val OPEN = '{'
    private const val CLOSE = '}'

    /**
     * Разобрать [template] с подстановкой значений из [ctx].
     *
     * Никогда не бросает: любой мусор внутри скобок становится
     * `UNKNOWN`-фрагментом.
     */
    fun resolve(template: String, ctx: PlaceholderContext): ResolvedText {
        val fragments = mutableListOf<ResolvedFragment>()
        val unknown = mutableListOf<String>()
        val plain = StringBuilder()

        var i = 0
        while (i < template.length) {
            val ch = template[i]
            if (ch != OPEN) {
                plain.append(ch)
                i++
                continue
            }

            // `{{...}}` — экранированный литерал: автор хочет показать
            // текст с фигурными скобками, не подставляя значение.
            //
            // Только одиночная `{{` недостаточна: без закрывающей пары
            // `{{credits}}` разобрался бы как `{` + плейсхолдер + `}`,
            // то есть подстановка всё равно произошла бы. Поэтому
            // проверяем обе скобки сразу.
            if (i + 1 < template.length && template[i + 1] == OPEN) {
                val escapeEnd = findEscapeEnd(template, i + 2)
                if (escapeEnd >= 0) {
                    // Экранирование даёт ЛИТЕРАЛ: `{{credits}}` → `{credits}`,
                    // то есть внешние двойные скобки снимаются, внутренние
                    // остаются как часть текста.
                    plain.append(OPEN)
                    plain.append(template, i + 2, escapeEnd + 1)
                    i = escapeEnd + 2
                    continue
                }
                // Нет закрывающей `}}` — считаем обычной открывающей скобкой.
                plain.append(OPEN)
                i += 2
                continue
            }

            val close = template.indexOf(CLOSE, i + 1)
            if (close < 0) {
                // Незакрытая скобка — не ошибка рендера: остаток текста
                // пишется как есть.
                plain.append(template, i, template.length)
                i = template.length
                break
            }

            // Сбрасываем накопленный авторский текст перед вставкой.
            flushPlain(plain, fragments)

            val raw = template.substring(i + 1, close)
            val resolved = resolveOne(raw, ctx)
            if (resolved == null) {
                unknown += "{$raw}"
                fragments += ResolvedFragment("{$raw}", FragmentKind.UNKNOWN)
            } else {
                fragments += resolved
            }
            i = close + 1
        }

        flushPlain(plain, fragments)
        return ResolvedText(fragments = fragments, unknown = unknown)
    }

    /**
     * Список всех плейсхолдеров в тексте, без резолва.
     *
     * Нужен валидатору: он проверяет **форму**, а не значения, — иначе
     * ошибка ловилась бы только когда у игрока есть нужный стат.
     */
    fun extract(template: String): List<String> {
        val result = mutableListOf<String>()
        var i = 0
        while (i < template.length) {
            if (template[i] != OPEN) {
                i++
                continue
            }
            if (i + 1 < template.length && template[i + 1] == OPEN) {
                i += 2
                continue
            }
            val close = template.indexOf(CLOSE, i + 1)
            if (close < 0) break
            result += template.substring(i + 1, close)
            i = close + 1
        }
        return result
    }

    private fun flushPlain(buffer: StringBuilder, into: MutableList<ResolvedFragment>) {
        if (buffer.isEmpty()) return
        into += ResolvedFragment(buffer.toString(), FragmentKind.PLAIN)
        buffer.setLength(0)
    }

    /**
     * Найти позицию закрывающей `}}`, начиная с [from]. `-1` — нет такой.
     *
     * Ищем именно двойную скобку: одиночная `}` внутри литерала не должна
     * завершать экранирование, иначе `{{a}b}}` разберётся неверно.
     */
    private fun findEscapeEnd(template: String, from: Int): Int {
        var i = from
        while (i + 1 < template.length) {
            if (template[i] == CLOSE && template[i + 1] == CLOSE) return i
            i++
        }
        return -1
    }

    /** Разобрать содержимое одной пары скобок. `null` — неизвестно. */
    private fun resolveOne(raw: String, ctx: PlaceholderContext): ResolvedFragment? {
        val body = raw.trim()
        if (body.isEmpty()) return null

        val colon = body.indexOf(':')
        val head = if (colon < 0) body else body.substring(0, colon)
        val tail = if (colon < 0) "" else body.substring(colon + 1)

        return when (head) {
            "credits" -> ctx.credits()?.let {
                ResolvedFragment(it.toString(), FragmentKind.CREDITS)
            }
            "day" -> ctx.day()?.let {
                ResolvedFragment(it.toString(), FragmentKind.DAY)
            }
            "stat" -> ctx.stat(tail)?.let {
                ResolvedFragment(it.toString(), FragmentKind.STAT)
            }
            "rep" -> ctx.reputation(tail)?.let {
                // Знак — часть отображения: «+5» и «5» читаются по-разному,
                // а отрицательная репутация должна быть очевидна.
                ResolvedFragment(if (it > 0) "+$it" else it.toString(), FragmentKind.REPUTATION)
            }
            "flag" -> ctx.flag(tail)?.let {
                ResolvedFragment(if (it) "да" else "нет", FragmentKind.FLAG)
            }
            "item" -> ctx.item(tail)?.let {
                ResolvedFragment(if (it > 0) "есть" else "нет", FragmentKind.ITEM)
            }
            "name" -> {
                val sub = tail.indexOf(':')
                if (sub < 0) null
                else when (tail.substring(0, sub)) {
                    "npc" -> ctx.npcName(tail.substring(sub + 1))?.let {
                        ResolvedFragment(it, FragmentKind.NAME)
                    }
                    "faction" -> ctx.factionName(tail.substring(sub + 1))?.let {
                        ResolvedFragment(it, FragmentKind.NAME)
                    }
                    else -> null
                }
            }
            else -> null
        }
    }
}
