package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo

/**
 * TD-108b / ACTIVITY Фаза 3: исполняемое условие **финала** квеста.
 *
 * ## Зачем
 *
 * До этой фазы финалы были захардкожены в `FinaleResolver` цепочкой `if`:
 * `burnout > 100` → BURNED_OUT, `teamSum >= threshold` → TOGETHER и т.д.
 * Добавить 8-й финал можно было только правкой Kotlin.
 *
 * Теперь условие — данные: резолвер сортирует финалы по `priority`
 * и берёт первый, чьё условие истинно.
 *
 * ## Почему не [Condition]
 *
 * `Condition` (соседний файл) — условие **шага** квеста
 * (`TALK_TO`/`KILL`/`VISIT`/`WAIT`). Это другой домен: шаг проверяется
 * движком прохождения, финал — резолвером. Смешивать нельзя.
 *
 * ## Почему не [FinaleSpec.condition]
 *
 * Там строка-описание для валидатора ("если burnout > 100"), она
 * никогда не исполняется.
 *
 * ## Детерминизм
 *
 * `RandomChance` берёт значение из [FinaleConditionContext.roll], а не
 * из глобального `Random()`. Иначе реплей (TD-230) разошёлся бы.
 */
@JsonTypeInfo(
    use = JsonTypeInfo.Id.NAME,
    include = JsonTypeInfo.As.PROPERTY,
    property = "type",
)
@JsonSubTypes(
    JsonSubTypes.Type(FinaleCondition.FlagSet::class, name = "FlagSet"),
    JsonSubTypes.Type(FinaleCondition.FlagNotSet::class, name = "FlagNotSet"),
    JsonSubTypes.Type(FinaleCondition.StatAbove::class, name = "StatAbove"),
    JsonSubTypes.Type(FinaleCondition.StatBelow::class, name = "StatBelow"),
    JsonSubTypes.Type(FinaleCondition.StatBetween::class, name = "StatBetween"),
    JsonSubTypes.Type(FinaleCondition.TeamSumAtLeast::class, name = "TeamSumAtLeast"),
    JsonSubTypes.Type(FinaleCondition.TeamSumAtLeastOffset::class, name = "TeamSumAtLeastOffset"),
    JsonSubTypes.Type(FinaleCondition.And::class, name = "And"),
    JsonSubTypes.Type(FinaleCondition.Or::class, name = "Or"),
    JsonSubTypes.Type(FinaleCondition.Not::class, name = "Not"),
    JsonSubTypes.Type(FinaleCondition.RandomChance::class, name = "RandomChance"),
    JsonSubTypes.Type(FinaleCondition.StepVisited::class, name = "StepVisited"),
    JsonSubTypes.Type(FinaleCondition.ItemHeld::class, name = "ItemHeld"),
    JsonSubTypes.Type(FinaleCondition.StringEquals::class, name = "StringEquals"),
    JsonSubTypes.Type(FinaleCondition.SumOfStats::class, name = "SumOfStats"),
)
sealed interface FinaleCondition {

    /** Флаг выставлен в `PlayerState.flags`. */
    data class FlagSet(
        @JsonProperty("flag") val flag: String,
    ) : FinaleCondition

    /** Флаг НЕ выставлен. */
    data class FlagNotSet(
        @JsonProperty("flag") val flag: String,
    ) : FinaleCondition

    /** Стат игрока строго больше порога. `StatAbove("burnout", 100)` = `burnout > 100`. */
    data class StatAbove(
        @JsonProperty("stat") val stat: String,
        @JsonProperty("value") val value: Int,
    ) : FinaleCondition

    /** Стат игрока строго меньше порога. */
    data class StatBelow(
        @JsonProperty("stat") val stat: String,
        @JsonProperty("value") val value: Int,
    ) : FinaleCondition

    /** Стат в диапазоне **включительно** `[from, to]`. */
    data class StatBetween(
        @JsonProperty("stat") val stat: String,
        @JsonProperty("from") val from: Int,
        @JsonProperty("to") val to: Int,
    ) : FinaleCondition

    /** Σ активных параметров команды ≥ порога из `StatSchema.teamThresholds`. */
    data class TeamSumAtLeast(
        @JsonProperty("threshold") val threshold: Int? = null,
    ) : FinaleCondition

    /**
     * Σ параметров команды ≥ порога **минус** смещение.
     *
     * Старый `ALMOST` был `teamSum >= teamThreshold - 50`. Смещение
     * в JSON, чтобы порог «почти» менялся без правки кода.
     */
    data class TeamSumAtLeastOffset(
        @JsonProperty("offset") val offset: Int = 50,
    ) : FinaleCondition

    /** Все условия истинны. Пустой список → `true` (нейтральный элемент). */
    data class And(
        @JsonProperty("all") val all: List<FinaleCondition> = emptyList(),
    ) : FinaleCondition

    /** Хотя бы одно истинно. Пустой список → `false`. */
    data class Or(
        @JsonProperty("any") val any: List<FinaleCondition> = emptyList(),
    ) : FinaleCondition

    /** Инверсия. */
    data class Not(
        @JsonProperty("not") val not: FinaleCondition,
    ) : FinaleCondition

    /**
     * Случайный шанс с детерминированным seed.
     *
     * @param chance вероятность в процентах 0..100
     * @param rollId стабильный id ролла: два разных `RandomChance` в одном
     *   финале не должны коррелировать
     * @param modifierStat стат, сдвигающий шанс (например `car_speed`)
     * @param modifierPerPoint на сколько процентных пунктов сдвигает
     *   каждая единица стата; отрицательное значение — штраф
     */
    data class RandomChance(
        @JsonProperty("chance") val chance: Int,
        @JsonProperty("rollId") val rollId: String = "default",
        @JsonProperty("modifierStat") val modifierStat: String? = null,
        @JsonProperty("modifierPerPoint") val modifierPerPoint: Int = 0,
    ) : FinaleCondition {
        /**
         * Итоговый шанс с учётом стата, всегда 0..100.
         *
         * Кламп обязателен: без него 10 пунктов стата при `perPoint = 15`
         * дают 150% и условие «всегда истинно»
         * даже когда автор задумывал рискованный бросок.
         */
        fun chanceFor(questStats: Map<String, Int>): Int {
            val stat = modifierStat
            if (stat == null || modifierPerPoint == 0) return chance
            val bonus = (questStats[stat] ?: 0) * modifierPerPoint
            return (chance + bonus).coerceIn(0, 100)
        }
    }

    /**
     * Шаг был посещён.
     *
     * Требует провайдера в контексте; без него — `false`.
     */
    data class StepVisited(
        @JsonProperty("stepId") val stepId: String,
    ) : FinaleCondition

    /**
     * Предмет есть у игрока или в квесте.
     *
     * **Заглушка до фазы 4a** (`CHECK_ITEM` / `ItemSource`). Без провайдера
     * всегда `false`: лучше финал не сработает, чем сработает по ложному
     * «предмет есть».
     */
    data class ItemHeld(
        @JsonProperty("itemId") val itemId: String,
        @JsonProperty("source") val source: String = "player",
    ) : FinaleCondition

    /**
     * ACTIVITY Фаза 5: строковый стат равен ожидаемому значению.
     *
     * Нужен для ввода паролей и кодов: «Сим-сим, откройся», «8».
     * Читает `ActiveActivity.stringStats`, а не `questStats` — числа
     * остаются в `questStats`, где уже работают `StatBetween` и сравнение.
     *
     * Сравнение **точное и с учётом регистра** намеренно: пароль, который
     * принимается без учёта регистра — это не пароль, и игрок не должен
     * ломать голову, почему `SIM-SIM` прошёл.
     */
    data class StringEquals(
        @JsonProperty("key") val key: String,
        @JsonProperty("value") val value: String,
    ) : FinaleCondition

    /**
     * ACTIVITY Фаза 5: сумма нескольких статов в диапазоне.
     *
     * Нужен для менеджмент-квестов, где распределяются ограниченные ресурсы:
     * «Таксист» — 104 страницы по 6 рубрикам, «Лыжный курорт» — бюджет по
     * трассам и отелям, «Выборы» — агитация по расам.
     *
     * `StatBetween` этого не умеет: он про **один** стат. Проверить
     * «ровно 104 страницы» через него нельзя — только «каждая рубрика
     * от 0 до 104», а это не то же самое: можно раздуть одну рубрику
     * и обнулить остальные.
     *
     * Границы включительные, как у `StatBetween`.
     *
     * @param stats имена статов в `questStats`
     * @param min нижняя граница суммы
     * @param max верхняя граница суммы
     */
    data class SumOfStats(
        @JsonProperty("stats") val stats: List<String> = emptyList(),
        @JsonProperty("min") val min: Int = Int.MIN_VALUE,
        @JsonProperty("max") val max: Int = Int.MAX_VALUE,
    ) : FinaleCondition
}

/**
 * Контекст вычисления финального условия.
 *
 * Отделён от `ActiveActivity`, чтобы `FinaleCondition` жил в `:activity-model`
 * без зависимости на движок. Резолвер заполняет вычисленные значения
 * (`teamSum`, `teamThreshold`).
 *
 * @param questStats статы игрока
 * @param playerFlags флаги из `PlayerState.flags`
 * @param teamSum Σ активных параметров команды (игрок + боты)
 * @param teamThreshold порог из `StatSchema.teamThresholds`
 * @param currentStepId текущий шаг (участвует в seed ролла)
 * @param questId id квеста (участвует в seed ролла)
 * @param day игровой день (участвует в seed ролла)
 * @param seed стабильный seed сессии
 */
data class FinaleConditionContext(
    val questStats: Map<String, Int> = emptyMap(),
    /** ACTIVITY Фаза 5: строковые статы (пароли, коды). */
    val stringStats: Map<String, String> = emptyMap(),
    val playerFlags: Set<String> = emptySet(),
    val teamSum: Int = 0,
    val teamThreshold: Int = 0,
    val currentStepId: String = "",
    val questId: String = "",
    val day: Int = 0,
    val seed: Long = 0L,
    val itemHeldProvider: ((itemId: String, source: String) -> Boolean)? = null,
    val visitedStepsProvider: ((stepId: String) -> Boolean)? = null,
) {
    fun stat(name: String): Int = questStats[name] ?: 0

    /**
     * Детерминированный ролл 0..99 для конкретного `rollId`.
     *
     * Считается **хешем от ключа**, а не последовательным вызовом `Random`:
     * иначе порядок вычисления условий (короткое замыкание в `And`/`Or`)
     * влиял бы на результат, и два прогона разошлись бы.
     */
    fun roll(rollId: String): Int {
        val key = "$questId|$currentStepId|$day|$rollId"
        val h = key.hashCode().toLong() xor seed
        return ((h * 2654435761L) ushr 1).toInt().mod(100)
    }
}

/**
 * Вычислить финальное условие. Чистая функция.
 *
 * `RandomChance` детерминирован через [FinaleConditionContext.roll].
 */
fun evaluateFinaleCondition(
    condition: FinaleCondition,
    ctx: FinaleConditionContext,
): Boolean = when (condition) {
    is FinaleCondition.FlagSet -> ctx.playerFlags.contains(condition.flag)
    is FinaleCondition.FlagNotSet -> !ctx.playerFlags.contains(condition.flag)
    is FinaleCondition.StatAbove -> ctx.stat(condition.stat) > condition.value
    is FinaleCondition.StatBelow -> ctx.stat(condition.stat) < condition.value
    is FinaleCondition.StatBetween -> {
        val v = ctx.stat(condition.stat)
        v in condition.from..condition.to
    }
    is FinaleCondition.TeamSumAtLeast -> {
        val threshold = condition.threshold ?: ctx.teamThreshold
        ctx.teamSum >= threshold
    }
    is FinaleCondition.TeamSumAtLeastOffset -> ctx.teamSum >= ctx.teamThreshold - condition.offset
    is FinaleCondition.And -> condition.all.all { evaluateFinaleCondition(it, ctx) }
    is FinaleCondition.Or -> condition.any.any { evaluateFinaleCondition(it, ctx) }
    is FinaleCondition.Not -> !evaluateFinaleCondition(condition.not, ctx)
    is FinaleCondition.RandomChance -> {
        val effective = condition.chanceFor(ctx.questStats)
        when {
            effective <= 0 -> false
            effective >= 100 -> true
            else -> ctx.roll(condition.rollId) < effective
        }
    }
    is FinaleCondition.StepVisited ->
        ctx.visitedStepsProvider?.invoke(condition.stepId) ?: false
    is FinaleCondition.ItemHeld ->
        ctx.itemHeldProvider?.invoke(condition.itemId, condition.source) ?: false
    is FinaleCondition.StringEquals -> ctx.stringStats[condition.key] == condition.value
    is FinaleCondition.SumOfStats -> {
        // Пустой список — не «сумма 0», а ошибка контента: такое условие
        // ничего не проверяет, и молча давать true нельзя.
        if (condition.stats.isEmpty()) false
        else {
            val sum = condition.stats.sumOf { ctx.stat(it) }
            sum in condition.min..condition.max
        }
    }
}
