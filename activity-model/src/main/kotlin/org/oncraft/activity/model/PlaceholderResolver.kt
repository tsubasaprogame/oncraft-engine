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
     * Сначала разворачиваются условные блоки (`{if flag:x}…{/if}`), затем
     * подставляются значения. Порядок важен: блок решает, **что** показывать,
     * а плейсхолдер — **как**.
     *
     * Никогда не бросает: любой мусор внутри скобок становится
     * `UNKNOWN`-фрагментом.
     */
    fun resolve(template: String, ctx: PlaceholderContext): ResolvedText {
        val expansion = expandConditionals(template, ctx)
        val fragments = mutableListOf<ResolvedFragment>()
        val unknown = expansion.broken.toMutableList()
        val plain = StringBuilder()
        val source = expansion.text

        var i = 0
        while (i < source.length) {
            val ch = source[i]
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
            if (i + 1 < source.length && source[i + 1] == OPEN) {
                val escapeEnd = findEscapeEnd(source, i + 2)
                if (escapeEnd >= 0) {
                    // Экранирование даёт ЛИТЕРАЛ: `{{credits}}` → `{credits}`,
                    // то есть внешние двойные скобки снимаются, внутренние
                    // остаются как часть текста.
                    plain.append(OPEN)
                    plain.append(source, i + 2, escapeEnd + 1)
                    i = escapeEnd + 2
                    continue
                }
                // Нет закрывающей `}}` — считаем обычной открывающей скобкой.
                plain.append(OPEN)
                i += 2
                continue
            }

            val close = source.indexOf(CLOSE, i + 1)
            if (close < 0) {
                // Незакрытая скобка — не ошибка рендера: остаток текста
                // пишется как есть.
                plain.append(source, i, source.length)
                i = source.length
                break
            }

            // Сбрасываем накопленный авторский текст перед вставкой.
            flushPlain(plain, fragments)

            val raw = source.substring(i + 1, close)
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

    // ══════════════════════════════════════════════════════════════
    // ACTIVITY Фаза 6: условные блоки `{if flag:x}…{/if}`
    // ══════════════════════════════════════════════════════════════

    /**
     * Развернуть условные блоки в тексте.
     *
     * Вызывается **до** [resolve]: блок решает, какой кусок текста вообще
     * существует, а плейсхолдеры внутри уже подставляются обычным путём.
     * Иначе пришлось бы смешивать две разные задачи в одном цикле.
     *
     * ## Синтаксис
     *
     * ```
     * {if flag:lied}Оксана смотрит с подозрением.{/if}
     * ```
     *
     * Поддерживается только `flag`, намеренно: это единственное условие,
     * которое не требует арифметики и не спорит с `Step.condition`.
     * «Если кредитов больше 100» уже выражается через шаги и `Choice.condition`,
     * и второй способ проверки только запутал бы автора.
     *
     * ## Почему незакрытый блок нельзя оставлять как есть
     *
     * Если `{/if}` потерян, текст после `{if …}` попал бы в плейсхолдер-парсер
     * как `UNKNOWN`-скобка — игрок увидел бы сырую разметку и не понял
     * причину. Здесь такая конструкция **отбрасывается целиком** (условие
     * ложно) и попадает в [ResolvedText.unknown] как маркер ошибки.
     */
    fun expandConditionals(template: String, ctx: PlaceholderContext): ConditionalExpansion {
        val open = "{if "
        val close = "{/if}"
        val out = StringBuilder()
        val broken = mutableListOf<String>()
        var i = 0

        while (i < template.length) {
            val start = template.indexOf(open, i)
            if (start < 0) {
                out.append(template, i, template.length)
                break
            }

            out.append(template, i, start)

            // Ищем конец открывающей скобки ищем после `{if `.
            val headerEnd = template.indexOf('}', start + open.length)
            val end = template.indexOf(close, start)

            if (headerEnd < 0 || end < 0 || headerEnd > end) {
                // Незакрытая или битая конструкция: выбрасываем её вместе
                // с остатком — честнее, чем показать сырую разметку.
                broken += template.substring(start, minOf(template.length, start + 40))
                i = template.length
                break
            }

            val condition = template.substring(start + open.length, headerEnd).trim()
            val body = template.substring(headerEnd + 1, end)
            val keep = evaluateCondition(condition, ctx)

            if (keep == true) out.append(body)
            if (keep == null) broken += "{if $condition}"

            i = end + close.length
        }

        return ConditionalExpansion(text = out.toString(), broken = broken)
    }

    /**
     * Значение условия блока.
     *
     * `null` — условие не распознано или данных нет: блок не показывается,
     * но и не считается выполненным. Молчаливое `true` показало бы
     * секретный текст при любой опечатке.
     */
    private fun evaluateCondition(condition: String, ctx: PlaceholderContext): Boolean? {
        val colon = condition.indexOf(':')
        if (colon < 0) return null
        val kind = condition.substring(0, colon).trim()
        val arg = condition.substring(colon + 1).trim()
        if (arg.isEmpty()) return null

        return when (kind) {
            "flag" -> ctx.flag(arg)
            "item" -> ctx.item(arg)?.let { it > 0 }
            else -> null
        }
    }
}

/**
 * Результат [PlaceholderResolver.expandConditionals].
 *
 * @param text текст без условных блоков
 * @param broken битые условия — для валидатора и диагностики
 */
data class ConditionalExpansion(
    val text: String,
    val broken: List<String> = emptyList(),
) {
    val hasBroken: Boolean get() = broken.isNotEmpty()
}
