package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * TD-21: единая модель задания.
 *
 * Заменяет Mission + Quest (.qm/.qmm) + Dialogue-ветку.
 * Immutable. Один JSON = одна Activity.
 * Может генерироваться моддером или LLM.
 */
data class Activity @JsonCreator constructor(
    @JsonProperty("id") val id: String,
    @JsonProperty("kind") val kind: ActivityKind,
    @JsonProperty("title") val title: String,
    @JsonProperty("description") val description: String = "",
    @JsonProperty("steps") val steps: List<Step>,
    @JsonProperty("reward") val reward: Reward = Reward.EMPTY,
    @JsonProperty("source") val source: ActivitySource,
    @JsonProperty("repeatable") val repeatable: Boolean = false,
    @JsonProperty("version") val version: Int = 1,
    @JsonProperty("giverFacilityId") val giverFacilityId: String? = null,
    @JsonProperty("giverNpcId") val giverNpcId: String? = null,
    // TD-21.2: источник PLANET — на какой планете появляется.
    @JsonProperty("planetId") val planetId: String? = null,
    // TD-21.2: источник EVENT — какой eventKind триггерит (ship_killed, faction_control_changed, ...).
    @JsonProperty("eventKind") val eventKind: String? = null,
    // TD-21.2-fix: для kill-подобных событий — какая фракция жертвы
    // активирует activity (напр. "pirates"). Если null — матч по eventKind.
    @JsonProperty("eventFactionId") val eventFactionId: String? = null,
    @JsonProperty("returnToGiver") val returnToGiver: Boolean = false,
    @JsonProperty("turnInDialogueId") val turnInDialogueId: String? = null,
    @JsonProperty("turnInFacilityId") val turnInFacilityId: String? = null,
    @JsonProperty("turnInNpcId") val turnInNpcId: String? = null,
    @JsonProperty("tags") val tags: List<String> = emptyList(),
    // TD-22-quest-corelib: author-строки для дня (ключи d{day}...d{day}.{mode}.{flag}).
    @JsonProperty("authorLines") val authorLines: Map<String, String> = emptyMap(),
    // TD-22-customer: customer-строки (те же ключи, другой префикс резолва).
    @JsonProperty("customerLines") val customerLines: Map<String, String> = emptyMap(),
    // TD-22-compiler: одна реплика из пула (детерминированный выбор по playerId).
    @JsonProperty("compilerLines") val compilerLines: List<String> = emptyList(),
    // TD-22-quest-corelib: variant-строки сцены по дням (ключ: "d3.author_trusts").
    // linkedMapOf() — Jackson сохраняет порядок ключей JSON (LinkedHashMap по умолчанию).
    @JsonProperty("daySceneVariants") val daySceneVariants: Map<String, String> = linkedMapOf(),
    // TD-22-quest-corelib: финальные спецификации для author-line endings.
    @JsonProperty("internalFinales") val internalFinales: List<FinaleSpec> = emptyList(),
    /**
     * ACTIVITY Фаза 3: исполняемые правила финалов.
     *
     * Если пусто — работает старый захардкоженный `FinaleResolver.resolve()`.
     * Это защита обратной совместимости: контент без секции `finaleRules`
     * ведёт себя ровно как до фазы 3.
     */
    @JsonProperty("finaleRules") val finaleRules: List<FinaleRule> = emptyList(),
    // TD-22-quest-corelib: world-хуки — влияние на мир (репутация, предметы, NPC).
    @JsonProperty("worldHooks") val worldHooks: WorldHooks? = null,
    // ── Фаза 2 (TD-118) ──
    @JsonProperty("statConfigId")   val statConfigId: String? = null,
    @JsonProperty("socialConfigId") val socialConfigId: String? = null,
    @JsonProperty("sleepOptions")   val sleepOptions: List<SleepOption> = emptyList(),
    @JsonProperty("bidSpec")        val bidSpec: BidSpec? = null,
    @JsonProperty("maxSleepDebt")   val maxSleepDebt: Int = 3,
    // TD-125: подсказки системы, выбираются детерминированно по playerId+day
    @JsonProperty("tips")           val tips: List<String> = emptyList(),
    // TD-129: атмосферные события для терминала (ключ = phase name)
    @JsonProperty("ambientEvents")  val ambientEvents: Map<String, List<String>> = emptyMap(),
    // TD-137: скрыть служебную Activity из списка задач (smoke-тесты, заглушки контента).
    // Влияет только на UI-список — auto-accept по событию/планете не затрагивает.
    @JsonProperty("hidden")         val hidden: Boolean = false,
    /**
     * ACTIVITY Фаза 4a: какие инвентари доступны квесту.
     *
     * Пусто — квест не работает с предметами (поведение до фазы 4a,
     * обратная совместимость: старый JSON читается без миграции).
     * Значение `ship` требует, чтобы у игрока был корабль — валидатор
     * предупредит, если источник указан, а инвентаря нет.
     */
    @JsonProperty("inventorySources") val inventorySources: List<ItemSource> = emptyList(),
    /**
     * ACTIVITY Фаза 4a: конфиг экрана (панели, табы, variants).
     *
     * `null` — поведение до фазы 4a: экран строит захардкоженная вёрстка
     * в `ActivityDetailHost`. Это не временная заглушка, а часть контракта:
     * контент без конфига должен работать вечно, иначе любая правка схемы
     * ломает старые квесты.
     */
    @JsonProperty("screenConfig") val screenConfig: ScreenConfig? = null,
    /**
     * ACTIVITY Фаза 5 (TD-237): правила старения квеста.
     *
     * `null` или `isEnabled == false` — квест не стареет и всегда `FRESH`.
     * Это и есть поведение всех существующих активностей: они про старение
     * не знают, и менять их не надо.
     */
    @JsonProperty("stageRules") val stageRules: StageRules? = null,
    /**
     * ACTIVITY Фаза 5: статы, сбрасываемые в 0 при смене недели.
     *
     * Нужен менеджмент-симам: «Таксист» — 104 страницы и тираж каждую
     * неделю, «Лыжный курорт» — бюджет на неделю, «Выборы» — агитация
     * на день. Собрать это из `SET_QUEST_STAT 0` на каждом шаге значило бы
     * 48 действий в JSON вместо шести имён — и любая правка баланса
     * требовала бы правки в трёх местах.
     *
     * Пусто — поведение до этой фазы: ничего не сбрасывается.
     * Системные статы (`current_day`) сбрасывать нельзя — их отсекает код.
     */
    @JsonProperty("weeklyReset") val weeklyReset: List<String> = emptyList(),
    /**
     * ACTIVITY Фаза 5: какие механики активны в этом квесте.
     *
     * `null` — поведение до этой фазы: всё включено. Заданный список
     * выключает всё, чего в нём нет — детектив с одним инвентарём
     * не должен выгорать.
     */
    @JsonProperty("mechanics") val mechanics: MechanicsConfig? = null,
    // TD-196: сколько соцдействий (Choice.isSocial) разрешено за ДЕНЬ.
    // 0 или отрицательное = без ограничений. Влияет только на квесты БЕЗ socialConfigId.
    @JsonProperty("maxSocialPerDay") val maxSocialPerDay: Int = 0
) {
    init {
        require(id.isNotBlank()) { "Activity.id must not be blank" }
        require(title.isNotBlank()) { "Activity.title must not be blank" }
        require(steps.isNotEmpty()) { "Activity.steps must not be empty" }
        require(version >= 1) { "Activity.version must be >= 1" }
    }

    @get:JsonIgnore
    val firstStep: Step get() = steps.first()

    @get:JsonIgnore
    val isLore: Boolean get() = kind == ActivityKind.LORE

    @get:JsonIgnore
    val isWork: Boolean get() = kind == ActivityKind.WORK

    @get:JsonIgnore
    val isStory: Boolean get() = kind == ActivityKind.STORY

    @get:JsonIgnore
    val isAvailableAtStation: Boolean
        get() = source == ActivitySource.STATION && giverFacilityId != null

    @get:JsonIgnore
    val isAvailableAtPlanet: Boolean
        get() = source == ActivitySource.PLANET && planetId != null

    @get:JsonIgnore
    val isAvailableOnEvent: Boolean
        get() = source == ActivitySource.EVENT && eventKind != null

    @get:JsonIgnore
    val hasTurnInStep: Boolean
        get() = returnToGiver

    /**
     * Найти Step по id.
     */
    fun stepById(stepId: String): Step? = steps.find { it.id == stepId }

    /**
     * Вернуть все достижимые nextStepId (для валидации).
     */
    @get:JsonIgnore
    val reachableStepIds: Set<String>
        get() {
            val result = mutableSetOf<String>()
            steps.forEach { s ->
                s.nextStepId?.let { result += it }
                s.choices.forEach { c -> c.nextStepId?.let { result += it } }
            }
            return result
        }

    /**
     * Есть ли шаги, которые никто не указывает как next — их можно
     * достичь только как firstStep.
     */
    @get:JsonIgnore
    val orphanStepIds: Set<String>
        get() {
            val reachable = reachableStepIds
            return steps.map { it.id }
                .filter { it != firstStep.id }
                .filter { it !in reachable }
                .toSet()
        }
}
