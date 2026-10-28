package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * ACTIVITY Фаза 4b: что делать, если на точку сбора пришли не все.
 *
 * ## Почему политика — данные, а не код
 *
 * «Сколько ждать» и «что делать с опоздавшим» — это решение **автора
 * квеста**, а не движка. Один квест должен ждать вечно (сбор у сейфа),
 * другой — продолжать через три хода (облава), третий — выкинуть
 * опоздавшего и пересчитать барьер (турнир).
 *
 * Зашитая политика заставила бы правки контента менять код.
 *
 * ## Почему `timeout` в тиках, а не в минутах
 *
 * Тик — единица симуляции; минуты зависят от `secondsPerTick`, который
 * живёт в сейве. Хранить минуты значило бы держать второй источник
 * времени.
 *
 * @param mode поведение при неполном сборе
 * @param timeoutTicks сколько тиков ждать до срабатывания политики;
 *   `0` — ждать бессрочно (только для `WAIT_ALL`)
 * @param kickIdleTicks через сколько тиков простоя игрок считается
 *   отвалившимся (только для `WAIT_WITH_KICK`); `0` — не выкидывать
 */
data class SyncPolicy @JsonCreator constructor(
    @JsonProperty("mode") val mode: SyncMode = SyncMode.WAIT_ALL,
    @JsonProperty("timeoutTicks") val timeoutTicks: Int = 0,
    @JsonProperty("kickIdleTicks") val kickIdleTicks: Int = 0,
) {
    init {
        require(timeoutTicks >= 0) { "SyncPolicy.timeoutTicks must be >= 0" }
        require(kickIdleTicks >= 0) { "SyncPolicy.kickIdleTicks must be >= 0" }
    }

    /** Ждём бессрочно: барьер проходится только полным сбором. */
    @get:JsonIgnore
    val isUnbounded: Boolean get() = timeoutTicks == 0

    /**
     * Сколько тиков осталось ждать. `null` — без ограничения.
     *
     * Не уходит в минус: истёкший таймаут — это ноль, а не «минус пять».
     */
    fun remainingTicks(elapsedTicks: Int): Int? =
        if (isUnbounded) null else (timeoutTicks - elapsedTicks).coerceAtLeast(0)

    /** Сработала ли политика по времени. */
    fun isTimedOut(elapsedTicks: Int): Boolean =
        !isUnbounded && elapsedTicks >= timeoutTicks

    /** Пора ли выкидывать игрока по простою. */
    fun shouldKick(idleTicks: Int): Boolean =
        mode == SyncMode.WAIT_WITH_KICK && kickIdleTicks > 0 && idleTicks >= kickIdleTicks

    companion object {
        /** Дефолт: ждать всех, без ограничения по времени — прежнее поведение. */
        val WAIT_ALL_FOREVER: SyncPolicy = SyncPolicy()
    }
}

/**
 * ACTIVITY Фаза 4b: поведение барьера при неполном сборе.
 *
 * Значения соответствуют реальным сценариям, а не абстракциям:
 * каждый режим меняет ровно одну ветку в `Step.syncSatisfied`.
 */
enum class SyncMode {
    /**
     * Ждать всех. С `timeoutTicks = 0` — бессрочно.
     *
     * Подходит для драматургических якорей: «все собрались у сейфа».
     */
    WAIT_ALL,

    /**
     * Ждать `timeoutTicks`, затем **продолжить без опоздавших**.
     *
     * Опоздавший не выкидывается — он может вернуться и обнаружить,
     * что сюжет ушёл вперёд. Это осознанная цена нетерпения.
     */
    WAIT_WITH_TIMEOUT,

    /**
     * Ждать, но выкинуть простаивающих и **пересчитать** барьер.
     *
     * Отличие от таймаута: выкинутый перестаёт быть «принятым»,
     * поэтому следующая точка сбора его уже не ждёт.
     */
    WAIT_WITH_KICK,
}
