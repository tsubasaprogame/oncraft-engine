package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * TD-21: атомарный шаг Activity.
 *
 * - condition: что должно произойти.
 * - onComplete: что применить при завершении.
 * - choices: если есть — Step ждёт выбора игрока (UI).
 * - nextStepId: null — конец Activity.
 */
data class Step @JsonCreator constructor(
    @JsonProperty("id") val id: String,
    @JsonProperty("condition") val condition: Condition,
    @JsonProperty("onComplete") val onComplete: List<Action> = emptyList(),
    @JsonProperty("choices") val choices: List<Choice> = emptyList(),
    @JsonProperty("nextStepId") val nextStepId: String? = null,
    // TD-22-quest-corelib: день для author-line резолва. 0 = не привязан.
    @JsonProperty("day") val day: Int = 0,
    // TD-22-quest-corelib: сценографический текст для активного шага (заменяет describeCondition).
    @JsonProperty("sceneText") val sceneText: String? = null,
    // TD-118 Фаза 2: фаза дня (MORNING/EVENING/SLEEP/FORK/FINALE/NEUTRAL).
    @JsonProperty("phase") val phase: StepPhase? = null,
    /**
     * ACTIVITY Фаза 4a: картинка шага.
     *
     * Значение — `id` из `content/images/manifest.json` (например
     * `corelib/screen_d0_prologue`), а не путь к файлу: путь живёт в манифесте,
     * чтобы переименование не ломало контент молча.
     *
     * `null` — панель IMAGE покажет placeholder или скроется (решает UI).
     * Валидатор проверяет, что непустой `imageId` есть в манифесте.
     */
    @JsonProperty("imageId") val imageId: String? = null,
    /**
     * ACTIVITY Фаза 5: условие автоперехода на [nextStepId].
     *
     * Без него единственный ветвитель — игрок (`Choice`). Мир не мог
     * повернуть квест сам: «есть предмет X → шаг Y, иначе Z» выразить
     * было нечем (Ксенолог — выиграл/проиграл в игру акабосов,
     * Легкая работа — профессор жив/мёртв).
     *
     * Оценивается в момент завершения шага, на свежем состоянии — то есть
     * уже после `onComplete`, иначе флаг, поставленный самим шагом, был бы
     * невиден (типичная ловушка «условие читает то, что ещё не записано»).
     *
     * `null` — старое поведение: переход по `nextStepId` безусловен.
     */
    @JsonProperty("nextCondition") val nextCondition: FinaleCondition? = null,
    /**
     * ACTIVITY Фаза 5: куда идти, если [nextCondition] ложно.
     *
     * `null` + ложное условие → шаг не продвигается (_остаётся текущим_).
     * Это осознанно: автор, забывший ветку «иначе», должен это заметить,
     * а не получить молчаливый переход в никуда.
     */
    @JsonProperty("nextOnFalse") val nextOnFalse: String? = null,
    /**
     * ACTIVITY Фаза 5: поле ввода на шаге.
     *
     * `null` — обычный шаг. Задан — UI рисует поле ввода; введённое значение
     * движок кладёт в `stringStats[stat]`, а дальше его сравнивает
     * `StringEquals` в `Choice.condition` или `nextCondition`.
     *
     * Почему ввод — не Action: Action мутирует состояние в момент
     * `onComplete`, а здесь значение приходит от игрока **до** выбора
     * и должно быть видно условиям этого же шага.
     */
    @JsonProperty("input") val input: InputSpec? = null,
    /**
     * ACTIVITY Фаза 5 (TD-237): где шаг происходит.
     *
     * Формат — `system:<id>` или `facility:<id>`. Отдельного реестра
     * локаций нет: оба вида уже есть в мире (`StarSystem`/`Facility`),
     * и третий список неизбежно разошёлся бы с первыми двумя.
     *
     * `null` — шаг не привязан к месту (сцена в космосе, разговор в чате).
     * Проверка «игрок здесь» — `ConditionType.CHECK_LOCATION`, не это поле.
     */
    @JsonProperty("locationId") val locationId: String? = null,
    /**
     * ACTIVITY Фаза 5 (TD-237): цель шага для отображения.
     *
     * Только UI: в проверке не участвует (логика — в `condition`).
     * `null` — UI построит цель из `condition`.
     */
    @JsonProperty("objective") val objective: ObjectiveSpec? = null,
    /**
     * ACTIVITY Фаза 5: точка сбора для кооп-прохождения.
     *
     * `false` (по умолчанию) — обычный шаг: каждый игрок идёт своим путём,
     * не оглядываясь на остальных.
     *
     * `true` — **барьер**: шаг не активен, пока все принятые игроки не дошли
     * до него. Структура квеста становится чередованием
     * «разошлись (PARALLEL) — сошлись (SYNC)».
     *
     * ## Почему поле есть уже сейчас, а логики нет
     *
     * Барьер требует группы, а `ActivitySlices` сейчас — синглтон
     * на одного игрока (`playerId = "local_player"`). Поэтому сейчас
     * поле **не влияет ни на что**: оно фиксирует структуру контента
     * заранее, чтобы квесты можно было размечать точками сбора сегодня,
     * а логику включить в Фазе 4b без миграции контента.
     *
     * Это не «мёртвое поле ради галочки»: контракт закреплён тестом
     * соло-паритета, и любая будущая реализация обязана его сохранить —
     * в соло барьер всегда пройден (один игрок = все на месте).
     */
    @JsonProperty("sync") val sync: Boolean = false,
    /**
     * ACTIVITY Фаза 4b: поведение барьера, когда пришли не все.
     *
     * Дефолт — ждать вечно: ровно то, что делал `syncSatisfied` до
     * появления политики. Старый контент не знает про поле и работает
     * как раньше.
     */
    @JsonProperty("syncPolicy") val syncPolicy: SyncPolicy = SyncPolicy.WAIT_ALL_FOREVER,
    /**
     * ACTIVITY Фаза 5: ресурсы, меняющиеся при **первом** входе в шаг.
     *
     * Пусто — поведение до этой фазы: шаг не трогает статы сам.
     * Применяется только при первом посещении (`visitCount == 0`),
     * иначе точка возврата стала бы фармом ресурса.
     */
    @JsonProperty("tickStats") val tickStats: List<TickStat> = emptyList(),
    /**
     * ACTIVITY Фаза 5: мини-игра на шаге.
     *
     * `null` — обычный шаг. Задан — движение вперёд определяет исход игры,
     * а не `Choice`: игрок играет, и `onWin`/`onLose` закрывают шаг.
     *
     * Ссылка строковая намеренно: модель квеста не знает конкретные игры
     * (см. [MinigameRef]).
     */
    @JsonProperty("minigame") val minigame: MinigameRef? = null,
    /**
     * ACTIVITY Фаза 5: явный следующий шаг, минуя `Choice`.
     *
     * В паре с `nextCondition` даёт ветку «ввод верный → сюда».
     * `null` при заданном `input` — переход по выбранному `Choice`.
     */
) {
    init {
        require(id.isNotBlank()) { "Step.id must not be blank" }
    }

    @get:JsonIgnore
    val hasChoices: Boolean get() = choices.isNotEmpty()

    /** ACTIVITY Фаза 5: требует ли шаг ввода. */
    @get:JsonIgnore
    val hasInput: Boolean get() = input != null

    /** ACTIVITY Фаза 5: запускает ли шаг мини-игру. */
    @get:JsonIgnore
    val hasMinigame: Boolean get() = minigame != null

    @get:JsonIgnore
    val isTerminal: Boolean get() = nextStepId == null && choices.isEmpty()

    /** ACTIVITY Фаза 5: есть ли условный автопереход. */
    @get:JsonIgnore
    val hasConditionalTransition: Boolean get() = nextCondition != null

    /**
     * ACTIVITY Фаза 5: точка сбора в коопе.
     *
     * В соло всегда считается пройденной: единственный игрок уже на месте.
     * В коопе (Фаза 4b) — только когда дошли все принятые игроки.
     */
    @get:JsonIgnore
    val isSyncPoint: Boolean get() = sync

    /**
     * Найти choice по id.
     */
    fun choiceById(choiceId: String): Choice? = choices.find { it.id == choiceId }

    /**
     * Пройден ли барьер при данном числе дошедших игроков.
     *
     * Чистая функция — чтобы Фаза 4b не заводила второй способ
     * отвечать на тот же вопрос. Соло-паритет держится на дефолтах:
     * у обычного шага `sync = false`, и путь через барьер не выполняется
     * вообще.
     *
     * @param arrived число дошедших игроков
     * @param accepted число принятых игроков (в соло — 1)
     * @param elapsedTicks сколько тиков ждём на этом шаге
     * @param idlePlayerIds кто простаивал (для `WAIT_WITH_KICK`)
     */
    fun syncSatisfied(
        arrived: Int,
        accepted: Int,
        elapsedTicks: Int = 0,
        idlePlayerIds: Set<String> = emptySet(),
    ): Boolean {
        if (!sync) return true

        // Соло: барьер всегда пройден — держится и после появления политики.
        if (accepted <= 1) return true

        // Сбор полный — никакая политика не нужна.
        if (arrived >= accepted) return true

        return when (syncPolicy.mode) {
            // Ждём всех: истёкший timeoutTicks превращает это в таймаут.
            SyncMode.WAIT_ALL ->
                !syncPolicy.isUnbounded && syncPolicy.isTimedOut(elapsedTicks)

            // Таймаут: продолжаем без опоздавших, но никто не выкинут.
            SyncMode.WAIT_WITH_TIMEOUT -> syncPolicy.isTimedOut(elapsedTicks)

            // Кик: выкинутые перестают считаться — барьер пересчитывается.
            // Простой без данных о киках равен обычному ожиданию.
            SyncMode.WAIT_WITH_KICK ->
                idlePlayerIds.isNotEmpty() &&
                    (accepted - idlePlayerIds.size) <= arrived
        }
    }
}
