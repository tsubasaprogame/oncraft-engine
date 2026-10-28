package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * ACTIVITY Фаза 4b: квестовое состояние **всей группы**.
 *
 * ## Зачем, если есть `ActivityState`
 *
 * `ActivityState` — состояние одного игрока. В соло этого достаточно.
 * В коопе у каждого игрока свой прогресс по квесту (свои шаги, свои
 * `questStats`), но есть **общее**: расстановка на точках сбора
 * (`syncArrivals`) и общие флаги квеста.
 *
 * ## Почему копия `activities` для соло, а не пустая карта
 *
 * Скопировать нельзя — это тот же класс ошибки, что «копия `TeamState`»:
 * две копии одного состояния расходятся после первой записи.
 * Поэтому в соло [boards] пуст, а чтение идёт из [shared] — единственного
 * поля, которое соло-путь реально использует.
 *
 * @param shared состояние по умолчанию: в соло — единственное, в коопе —
 *   подложка для игроков без собственной доски
 * @param boards состояние по каждому игроку; пусто — соло
 * @param syncArrivals кто уже дошёл до точки сбора: `stepId → [playerId]`
 * @param sharedFlags флаги, общие на группу (не личные флаги игрока)
 */
data class GroupActivity @JsonCreator constructor(
    @JsonProperty("shared") val shared: ActivityState = ActivityState(),
    @JsonProperty("boards") val boards: Map<String, ActivityState> = emptyMap(),
    @JsonProperty("syncArrivals") val syncArrivals: Map<String, Set<String>> = emptyMap(),
    @JsonProperty("sharedFlags") val sharedFlags: Set<String> = emptySet(),
) {
    /** Соло: ни одной личной доски. */
    @get:JsonIgnore
    val isSolo: Boolean get() = boards.isEmpty()

    /**
     * Состояние конкретного игрока.
     *
     * Нет доски — возвращается [shared]: в соло это единственный источник,
     * и отдельная ветка кода для него не нужна.
     */
    fun stateOf(playerId: String): ActivityState = boards[playerId] ?: shared

    /** Кто дошёл до точки сбора [stepId]. */
    fun arrivalsAt(stepId: String): Set<String> = syncArrivals[stepId].orEmpty()

    /**
     * Отметить игрока дошедшим до точки сбора.
     *
     * Идемпотентно: повторный вход того же игрока не растёт. Без этого
     * барьер мог бы «пройтись» дважды на возврате на шаг.
     */
    fun withArrival(stepId: String, playerId: String): GroupActivity =
        copy(syncArrivals = syncArrivals + (stepId to (arrivalsAt(stepId) + playerId)))

    /** Снять отметку — при возврате на предыдущий шаг. */
    fun withoutArrival(stepId: String, playerId: String): GroupActivity {
        val rest = arrivalsAt(stepId) - playerId
        return copy(
            syncArrivals = if (rest.isEmpty()) syncArrivals - stepId else syncArrivals + (stepId to rest),
        )
    }

    /**
     * Записать состояние игрока.
     *
     * В соло ([isSolo]) пишет в [shared] — отдельный путь для него не нужен.
     *
     * @param forceCoop записать именно личную доску, даже если других
     *   досок пока нет. Нужно в момент, когда первый игрок включает кооп:
     *   без него запись ушла бы в [shared] и смешалась с соло-состоянием.
     */
    fun withStateOf(
        playerId: String,
        state: ActivityState,
        forceCoop: Boolean = false,
    ): GroupActivity =
        if (isSolo && !forceCoop) copy(shared = state)
        else copy(boards = boards + (playerId to state))

    /** Заменить общий флаг. */
    fun withSharedFlag(flag: String): GroupActivity =
        copy(sharedFlags = sharedFlags + flag)
}
