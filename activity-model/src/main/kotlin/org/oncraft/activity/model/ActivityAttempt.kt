package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * ACTIVITY Фаза 5: одна завершённая попытка прохождения активности.
 *
 * ## Зачем, если уже есть `repeatable`
 *
 * `Activity.repeatable` — это **флаг**, разрешающий повтор. Он уже работает
 * (`ActivityEngine.start` не пускает в завершённую активность, если флаг
 * `false`). Но он ничего не помнит: сколько раз проходили, чем кончилось,
 * когда закрыли.
 *
 * Без истории невозможно:
 *  - **cooldown** («вернись через 3 дня») — нужно `closedAtTick`;
 *  - **вариации** («на втором заходе преступник другой») — нужно `attemptNumber`;
 *  - **разный текст** («NPC помнит, что ты уже врал») — нужно, чтобы квест
 *    умел отличать первое прохождение от второго. `STEP_VISITED` этого
 *    не может: при повторном старте создаётся новый `ActiveActivity`
 *    и счётчик посещений обнуляется.
 *
 * ## Почему append-only
 *
 * Записи не редактируются и не удаляются. Историю нельзя «переписать» —
 * иначе реплей и статистика разойдутся с реальностью.
 *
 * @param activityId какую активность проходили
 * @param attemptNumber номер попытки, начиная с 1
 * @param closedAtTick тик закрытия (для cooldown)
 * @param finaleId чем кончилось (`null` — завершена без финала)
 */
data class ActivityAttempt @JsonCreator constructor(
    @JsonProperty("activityId") val activityId: String,
    @JsonProperty("attemptNumber") val attemptNumber: Int = 1,
    @JsonProperty("closedAtTick") val closedAtTick: Long = 0L,
    @JsonProperty("finaleId") val finaleId: String? = null,
) {
    init {
        require(activityId.isNotBlank()) { "ActivityAttempt.activityId must not be blank" }
        require(attemptNumber >= 1) { "ActivityAttempt.attemptNumber must be >= 1" }
    }
}

/**
 * ACTIVITY Фаза 5: журнал попыток игрока.
 *
 * Хранится в `PlayerState.attempts`. Append-only, как и [ActivityAttempt].
 *
 * `emptyList()` — поведение до этой фазы: старые сейвы читаются без миграции.
 */
data class AttemptLog @JsonCreator constructor(
    @JsonProperty("attempts") val attempts: List<ActivityAttempt> = emptyList(),
) {
    /** Сколько раз активность уже проходили (закрывали). */
    fun countFor(activityId: String): Int =
        attempts.count { it.activityId == activityId }

    /** Номер СЛЕДУЮЩЕЙ попытки: первая — 1. */
    fun nextAttemptNumber(activityId: String): Int = countFor(activityId) + 1

    /** Последняя закрытая попытка по активности, если была. */
    fun lastFor(activityId: String): ActivityAttempt? =
        attempts.lastOrNull { it.activityId == activityId }

    /** Тик последнего закрытия, если активность закрывали. */
    fun lastClosedTick(activityId: String): Long? = lastFor(activityId)?.closedAtTick

    /**
     * Готова ли активность к повтору после [cooldownDays] игровых дней.
     *
     * `cooldownDays <= 0` — повтора ждать не нужно.
     *
     * **Длина дня не константа:** в проекте день — это
     * `GameTime.SECONDS_PER_DAY / secondsPerTick` тиков, а `secondsPerTick`
     * живёт в сейве. Поэтому функция принимает [ticksPerDay] снаружи,
     * а не угадывает его. Вызывающий берёт готовое значение из `GameTime`.
     *
     * `nowTick < closedAtTick` (сейв из будущего / откат часов) — считаем,
     * что ждать ещё надо: лучше заблокировать повтор, чем открыть его раньше
     * времени из-за кривого сейва.
     */
    fun isCooldownOver(
        activityId: String,
        nowTick: Long,
        cooldownDays: Int,
        ticksPerDay: Long,
    ): Boolean {
        if (cooldownDays <= 0) return true
        val closed = lastClosedTick(activityId) ?: return true
        if (ticksPerDay <= 0L) return false
        val elapsedDays = (nowTick - closed) / ticksPerDay
        return elapsedDays >= cooldownDays
    }

    /** Записать завершённую попытку. */
    fun withAttempt(attempt: ActivityAttempt): AttemptLog =
        copy(attempts = attempts + attempt)

    @get:JsonIgnore
    val isEmpty: Boolean get() = attempts.isEmpty()
}
