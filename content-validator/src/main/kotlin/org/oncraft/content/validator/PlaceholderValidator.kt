package org.oncraft.content.validator

import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.PlaceholderContext
import org.oncraft.activity.model.PlaceholderResolver

/**
 * ACTIVITY Фаза 6: проверка плейсхолдеров в текстах активности.
 *
 * ## Зачем отдельный валидатор
 *
 * Опечатка вроде `{credits_total}` не должна доживать до игрока: он увидит
 * фигурные скобки и решит, что игра сломана. Ловить надо **при загрузке
 * контента**, а не при рендере.
 *
 * ## Что проверяется и что нет
 *
 * Проверяется **форма**: тип плейсхолдера из закрытого списка и наличие
 * обязательного аргумента. Не проверяется **наличие данных**: репутация
 * с пиратами может быть нулевой или отсутствовать у конкретного игрока —
 * это не ошибка контента, а состояние мира.
 *
 * ## Почему ERROR, а не WARNING
 *
 * `{credits_total}` гарантированно покажется игроку как текст. Это не стиль
 * и не придирка — это видимый дефект. Второй раз его увидит каждый игрок.
 */
object PlaceholderValidator {

    /**
     * Контекст для проверки **формы** условных блоков.
     *
     * Возвращает `false` вместо `null`: валидатор не знает состояния
     * игрока, и `null` ("неизвестно") означал бы «битое условие» для
     * любого корректного блока. Битость здесь — это только отсутствие
     * `{/if}` или нераспознанный тип условия.
     */
    private val ShapeContext: PlaceholderContext = object : PlaceholderContext {
        override fun credits(): Long? = 0L
        override fun reputation(factionId: String): Int? = 0
        override fun flag(flag: String): Boolean? = false
        override fun item(itemId: String): Int? = 0
        override fun stat(statId: String): Int? = 0
        override fun day(): Int? = 1
        override fun npcName(npcId: String): String? = npcId
        override fun factionName(factionId: String): String? = factionId
    }

    /** Типы без аргумента. */
    private val NO_ARGUMENT = setOf("credits", "day")

    /** Типы с одним аргументом после двоеточия. */
    private val ONE_ARGUMENT = setOf("stat", "rep", "flag", "item")

    /**
     * Проверить все текстовые поля активности.
     *
     * Поля: `sceneText`, `daySceneVariants`, `authorLines`, `customerLines`,
     * `compilerLines`. Тексты выборов тоже проверяются — они видны игроку
     * ровно так же.
     */
    fun validate(activity: Activity): List<ValidationIssue> {
        val issues = mutableListOf<ValidationIssue>()
        val source = "activity:${activity.id}"

        fun check(field: String, text: String?) {
            if (text.isNullOrBlank()) return

            // ACTIVITY Фаза 6: битые условные блоки.
            // `{if flag:x} без {/if}` не должен доживать до игрока:
            // он увидел бы обрезанный текст и не понял причину.
            //
            // Валидатор проверяет **форму**, а не значение: контекста игрока
            // здесь нет, и `EMPTY.flag()` вернул бы `null` даже для корректного
            // блока. Поэтому значение флага всегда `false`, а о битости
            // судит только отсутствие `{/if}`.
            val expansion = PlaceholderResolver.expandConditionals(text, ShapeContext)
            expansion.broken.forEach { broken ->
                issues += ValidationIssue(
                    severity = Severity.ERROR,
                    source = source,
                    field = field,
                    value = broken,
                    message = "Условный блок не закрыт или не распознан: '$broken'",
                )
            }

            // Плейсхолдеры проверяются по ИСХОДНОМУ тексту: блок может
            // быть скрыт значением флага, но опечатка внутри всё равно
            // должна ловиться.
            for (placeholder in PlaceholderResolver.extract(text)) {
                // Служебные части условного блока — не плейсхолдеры.
                // `{if flag:x}` и `{/if}` разбирает `expandConditionals`,
                // а `problemOf` о них ничего не знает и ругался бы зря.
                if (placeholder.startsWith("if ") || placeholder == "/if") continue

                val problem = problemOf(placeholder)
                if (problem != null) {
                    issues += ValidationIssue(
                        severity = Severity.ERROR,
                        source = source,
                        field = field,
                        value = "{$placeholder}",
                        message = problem,
                    )
                }
            }
        }

        activity.steps.forEach { step ->
            check("${step.id}.sceneText", step.sceneText)
            step.choices.forEach { choice ->
                check("${step.id}.choice:${choice.id}.text", choice.text)
            }
        }
        activity.daySceneVariants.entries.forEach { e -> check("daySceneVariants.${e.key}", e.value) }
        activity.authorLines.entries.forEach { e -> check("authorLines.${e.key}", e.value) }
        activity.customerLines.entries.forEach { e -> check("customerLines.${e.key}", e.value) }
        activity.compilerLines.forEachIndexed { i, text -> check("compilerLines[$i]", text) }

        return issues
    }

    /**
     * Описание проблемы или `null`, если плейсхолдер корректен.
     *
     * Отдельная функция — чтобы тесты проверяли правило, а не обход полей.
     */
    fun problemOf(placeholder: String): String? {
        val body = placeholder.trim()
        if (body.isEmpty()) return "пустой плейсхолдер"

        val colon = body.indexOf(':')
        val head = if (colon < 0) body else body.substring(0, colon)
        val tail = if (colon < 0) "" else body.substring(colon + 1)

        if (head in NO_ARGUMENT) {
            return if (tail.isEmpty()) null
            else "плейсхолдер {$head} не принимает аргумент, получил '$tail'"
        }

        if (head in ONE_ARGUMENT) {
            return if (tail.isNotBlank()) null
            else "плейсхолдер {$head} требует аргумент, например {$head:burnout}"
        }

        if (head == "name") {
            val sub = tail.indexOf(':')
            if (sub < 0) return "плейсхолдер {name} требует вид и id: {name:npc:sidorov}"
            val kind = tail.substring(0, sub)
            if (kind != "npc" && kind != "faction") {
                return "неизвестный вид имени '$kind', допустимы npc и faction"
            }
            return if (tail.substring(sub + 1).isNotBlank()) null
            else "после вида имени нужен id: {name:$kind:<id>}"
        }

        return "неизвестный плейсхолдер {$body}; допустимы credits, day, stat, rep, flag, item, name"
    }
}
