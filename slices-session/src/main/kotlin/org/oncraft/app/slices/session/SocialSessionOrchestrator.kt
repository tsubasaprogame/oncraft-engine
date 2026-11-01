package org.oncraft.app.slices.session

import kotlin.random.Random
import org.oncraft.activity.model.Chat
import org.oncraft.activity.model.ChatMessage
import org.oncraft.event.model.EventBus
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.social.engine.SocialAdapter
import org.oncraft.social.engine.SocialApplier
import org.oncraft.social.engine.SocialResult
import org.oncraft.social.model.SocialActionId
import org.oncraft.social.model.SocialConfig
import org.oncraft.stat.model.StatDelta
import org.oncraft.stat.model.StatId
import org.oncraft.stat.model.StatConfig

/** TD-200: сколько сообщений держим в живом логе. */
private const val CHAT_LOG_LIMIT = 60

/**
 * Оркестратор социального действия в :slices-session.
 *
 * Связывает три слоя:
 *   - SocialAdapter (resolve + publish)
 *   - SocialApplier (pure apply)
 *   - PlayerEngine (атомарная запись)
 *
 * Suspend: playerEngine.updateActive suspend (Mutex).
 *
 * ДОЛГ: candidateProvider = константа в solo. Заменить на session.players
 * в TD-35 (coop). InstanceRegistry для social-witness НЕ использовать —
 * там NPC-корабли (пираты, торговцы), не члены команды.
 */
class SocialSessionOrchestrator(
    private val playerEngine: PlayerEngine,
    eventBus: EventBus,
    // Выносим в публичное поле для UI
    val socialCandidates: List<String> = DEFAULT_SOLO_BOTS
) {
    companion object {
        val DEFAULT_SOLO_BOTS: List<String> = listOf("bot_1", "bot_2", "bot_3")
    }

    private val socialAdapter = SocialAdapter(eventBus) { socialCandidates }

    /**
     * TD-169: двухфазный чат.
     *
     * Результат последнего применённого соцдействия в виде готовой фразы
     * игрока и реакций ботов. UI сначала «набирает» фразу через ChatInputBar,
     * и только потом вызывает [appendChatMessages] — так сообщение попадает
     * в чат ПОСЛЕ анимации, а не до неё (раньше поле догоняло уже готовый пузырь).
     */
    data class PendingChat(
        val activityId: String,
        val phrase: ChatMessage,
        val botReactions: List<ChatMessage>,
    )

    @Volatile
    var pendingChat: PendingChat? = null
        private set

    /**
     * Записать отложенные сообщения в лог (вызывается UI после анимации).
     */
    suspend fun appendChatMessages(messages: List<ChatMessage>): Boolean =
        appendChatMessages(pendingChat?.activityId, messages)

    suspend fun appendChatMessages(activityId: String?, messages: List<ChatMessage>): Boolean {
        if (activityId == null || messages.isEmpty()) return false
        var ok = false
        playerEngine.updateActive { state ->
            val act = state.activities.active[activityId] ?: return@updateActive state
            ok = true
            // TD-205: НИКАКОГО дедупа по тексту.
            //
            // Раньше здесь стоял фильтр по (author + senderId + text) —
            // и игрок мог три раза подряд сказать «…» или одну и ту же фразу
            // (pickFresh после исчерпания пула возвращает старые), а второе
            // и третье сообщения молча выбрасывались. Игрок видел анимацию
            // набора, но своего пузыря в чате не было.
            //
            // От двойной записи защищает не текст, а pendingChat:
            // записываем только если он ещё не обнулён (см. вызов с передачей
            // PendingChat ниже).
            val newLog = (act.chatLog + messages).takeLast(CHAT_LOG_LIMIT)
            val updated = state.activities.copy(
                active = state.activities.active + (activityId to act.copy(chatLog = newLog))
            )
            // ACTIVITY Фаза 4b: в коопе писать надо в ЛИЧНУЮ ДОСКУ.
            //
            // `stateOfGroup` читает `group.stateOf(playerId)`, а не
            // `activities`, поэтому без этой ветки сообщения уходили бы
            // в состояние, которое в коопе никто не читает — игрок
            // видел бы анимацию набора без своего пузыря в чате.
            val group = state.group
            if (group == null) {
                state.copy(activities = updated)
            } else {
                state.copy(
                    activities = updated,
                    group = group.withStateOf(playerEngine.playerId, updated, forceCoop = true),
                )
            }
        }
        pendingChat = null
        return ok
    }

    /**
     * TD-205: атомарная запись pendingChat в лог.
     *
     * Проверяет, что [pending] — всё ещё ТОТ САМЫЙ pendingChat (а не следующий),
     * и обнуляет его в том же вызове. Двойная запись невозможна по построению:
     * второй вызов найдёт pendingChat == null и выйдет без действий.
     */
    suspend fun flushPendingChat(pending: PendingChat): Boolean {
        if (pendingChat !== pending) return false   // уже записано или заменено
        pendingChat = null
        return appendChatMessages(pending.activityId, listOf(pending.phrase) + pending.botReactions)
    }

    /**
     * Разрешить, применить и опубликовать социальное действие.
     *
     * @param actionId       id действия из SocialConfig
     * @param socialConfig   полный SocialConfig (из RegistrySlices.socialConfigs)
     * @param statConfig     полный StatConfig (из RegistrySlices.statConfigs)
     * @param actorId        кто выполняет (= playerId в solo)
     * @param activityId     id активности (для атомарного обновления questStats/botStats)
     * @param targetId       на кого (null для silent)
     * @param currentDay     текущий день квеста (для защиты от спама)
     * @param systemId       текущая система
     * @param tick           игровой тик
     * @param rng            seeded RNG
     *
     * @return SocialResult или ошибка, если actionId не найден в config.
     */
    suspend fun applySocialAction(
        actionId: SocialActionId,
        socialConfig: SocialConfig,
        statConfig: StatConfig,
        actorId: String,
        activityId: String,
        targetId: String?,
        currentDay: Int,
        systemId: String?,
        tick: Long,
        rng: Random
    ): Result<SocialResult> {
        val usedKey = "social_used_day_$currentDay"
        
        val playerState = playerEngine.current().getOrNull()
            ?: return Result.failure(IllegalStateException("Player state unavailable"))
            
        val activeState = playerState as? org.oncraft.player.model.PlayerState.Active
            ?: return Result.failure(IllegalStateException("Player is not active"))

        val currentActivity = activeState.activities.active[activityId]
            ?: return Result.failure(IllegalStateException("Activity $activityId is not active"))

        if (currentActivity.questStats[usedKey] == 1) {
            return Result.failure(IllegalStateException("Social action already used today"))
        }

        val action = socialConfig.schema.findAction(actionId)
            ?: return Result.failure(
                IllegalArgumentException("no action $actionId in SocialConfig")
            )

        // TD-139: валидация оплаты ДО resolve. UI блокирует кнопку, но клиент мог
        // нажать на устаревшее состояние — движок отбивает сам.
        // questStats не инициализируется при accept/restart (долг TD-140), поэтому
        // отсутствующий ключ берём из конфига: параметр → ресурс → 0.
        val insufficient = action.cost.deltas
            .filter { it.amount < 0 }
            .firstOrNull { delta ->
                val current = currentActivity.questStats[delta.id.raw]
                    ?: statConfig.schema.findParameter(delta.id)?.start
                    ?: statConfig.resources.findResource(delta.id)?.start
                    ?: 0
                current + delta.amount < 0
            }
        if (insufficient != null) {
            return Result.failure(
                IllegalStateException("insufficient ${insufficient.id.raw} for ${actionId.raw}")
            )
        }

        val activeStats = statConfig.schema.activeParameters().map { it.id }

        val result = try {
            socialAdapter.resolve(
                action = action,
                actorId = actorId,
                targetId = targetId,
                activeStats = activeStats,
                config = socialConfig,
                systemId = systemId,
                tick = tick,
                rng = rng
            )
        } catch (e: Exception) {
            return Result.failure(e)
        }

        var applied = false
        try {
            playerEngine.updateActive { state ->
                val act = state.activities.active[activityId] ?: return@updateActive state
                
                val socialApplied = SocialApplier.apply(
                    result = result,
                    playerStats = act.questStats,
                    botStats = act.botStats,
                    flags = state.flags,
                    statConfig = statConfig
                )
                
                // TD-126: поймали с поличным — штраф +20 выгорания
                // TD-133: burnout живёт до 200; потолок 100 съедал выгорание и делал
                // BURNED_OUT (burnout > 100) недостижимым в живом коде.
                //
                // Потолок берётся из `ActivityEngine.BURNOUT_CAP`, а не литералом:
                // здесь был свой `200`, и правка одного числа оставляла второе врать.
                val caughtBurnout = if (result.wasCaught) {
                    mapOf(
                        "burnout" to ((act.questStats["burnout"] ?: 0) + 20)
                            .coerceAtMost(org.oncraft.activity.engine.ActivityEngine.BURNOUT_CAP),
                    )
                } else {
                    emptyMap()
                }
                
                // TD-127: скрытые флаги — запоминаем факт действия (даже если не поймали)
                val extraFlags = mutableSetOf<String>()
                if (result.action == SocialActionId.STEAL) extraFlags.add("stole_something")
                if (result.action == SocialActionId.LIE) extraFlags.add("lied_something")
                
                // TD-165: пулы фраз для игрока.
                // Тон — археология 8000-х: люди копают софт 2003 года и комментируют
                // его ритуалы, а не свои рабочие будни. Мемы 2020-х убраны.
                val helpPhrases = listOf(
                    "Держи, я поправил твой код. Он теперь собирается. Не спрашивай, почему — я сам не понял.",
                    "Я глянул твой коммит. Там была одна ошибка, и, судя по комментарию, она была там с 2003-го.",
                    "Не благодари. Просто в следующий раз смотри, что пушишь. Хотя бы раз в двадцать лет.",
                    "Забрал твой баг себе. У меня их много, ещё один не испортит статистику.",
                    "Починил. Комментарий не менял — он мне нравится больше, чем код под ним.",
                    "Твой тест падал двадцать лет. Я его выключил. Теперь не падает. Ты доволен?",
                    "Держи патч. Внутри ничего не поменялось, но теперь оно хотя бы не шумит.",
                    "Помог. Записал в лог. Лог ведётся с 2003-го, ты в нём триста сорок первый.",
                    "Отдал тебе свою стабильность. Мне она всё равно не нужна — я и так не падаю."
                )
                val liePhrases = listOf(
                    "Я всё сделал. Код не компилируется. Наверное, компилятор устал.",
                    "Работал всю ночь. Результат? Почти. Считай, что готово.",
                    "Я не трогал твой код. Он сам сломался. Так бывает со старыми вещами.",
                    "У меня всё зелёное. Ну, было зелёным. Потом стало не зелёным.",
                    "Я прочитал документацию. Там нет ничего. Я тоже ничего не сделал. Мы квиты.",
                    "Мой коммит в ветке. Какой ветке? Той самой.",
                    "Не я. Честно. Я вообще спал. Технически — не просыпался.",
                    "Это не баг, это поведение. Оно унаследовано. От предков.",
                    "Всё под контролем. Контроль немного отвернулся."
                )
                val stealPhrases = listOf(
                    "Я на секунду возьму твой код. Для референса. Верну. Наверное.",
                    "Твой алгоритм такой изящный. Я его скопирую. Для вдохновения. И для релиза.",
                    "Я не ворую. Я провожу аудит. Аудит показал, что мне нужна эта функция.",
                    "Забрал твою функцию. У тебя их две, у меня ни одной. Справедливо.",
                    "Твой код лучше моего. Это не комплимент, это причина.",
                    "Я одолжил. Слово «одолжил» пишется без кавычек. Пока.",
                    "Перенёс твой модуль к себе. Он там прижился. Больше не отдам.",
                    "Копирую не код, а подход. Подход оказался лучше кода.",
                    "Взял. Не украл — оптимизировал распределение кода в команде."
                )
                val witnessPhrases = listOf(
                    "Я видел, как он копировал чужой код. В три ночи. Тихо.",
                    "Он сказал, что поможет, а сам сидел и смотрел. Я всё видел.",
                    "Я не сплетник. Но этот человек не тот, за кого себя выдаёт.",
                    "Фиксирую: он трогал то, что трогать не велели. Я запомнил.",
                    "У меня всё в логе. Лог ведётся двадцать лет. К нему нет вопросов.",
                    "Не обвиняю. Просто рассказываю. Разница в том, что мне верят.",
                    "Он взял. Я промолчал. Это было вчера. Сегодня я не молчу.",
                    "Свидетельствую: код был, кода нет. Остальное — догадки."
                )
                val silentPhrases = listOf(
                    "...",
                    "Я ничего не сказал. Запомните это — потом пригодится.",
                    "Тишина — это тоже ответ. Просто его долго расшифровывать.",
                    "Мне нечего добавить. Всё, что нужно, уже в логе.",
                    "Я промолчу. В этом проекте молчание уже почти достижение.",
                    "Без комментариев. Я буквально без комментариев — их удалили в 2003-м.",
                    "Прочитал. Не ответил. Оба действия считаю работой.",
                    "Не буду мешать. Вы и без меня справляетесь. Пока."
                )

                val rng = kotlin.random.Random.Default

                // TD-170: выбор фразы без повторов.
                // Раньше был просто random(rng): при 9 фразах и 3-4 одинаковых
                // действиях за партию повторы почти гарантированы — чат выглядел
                // так, будто пул один и тот же.
                // Теперь исключаем те фразы, что уже звучали в этом Activity.
                fun pickFresh(candidates: List<String>, used: Set<String>): String {
                    val fresh = candidates.filter { it !in used }
                    // Все перебрали — начинаем заново, но берём не последнюю.
                    return if (fresh.isNotEmpty()) fresh.random(rng) else candidates.random(rng)
                }

                val usedPhrases = act.usedSocialPhrases

                val phraseText = when (result.action.raw) {
                    "help" -> pickFresh(helpPhrases, usedPhrases)
                    "lie" -> pickFresh(liePhrases, usedPhrases)
                    "steal" -> pickFresh(stealPhrases, usedPhrases)
                    "witness" -> pickFresh(witnessPhrases, usedPhrases)
                    "silent" -> pickFresh(silentPhrases, usedPhrases)
                    else -> result.action.raw
                }
                // TD-200: текст чистый, адресат — в target.
                val playerMessage = Chat.player(
                    day = currentDay,
                    text = phraseText,
                    target = if (result.action.raw == "silent") null else targetId,
                )

                // Реакция ботов
                // TD-204: ЕДИНАЯ МОДЕЛЬ ДЛЯ ВСЕХ ДЕЙСТВИЙ.
                //
                // Раньше help шёл по ветке else и давал ОДНУ реплику,
                // а lie/steal могли дать ещё и свидетеля — и в лог уходило
                // 2–3 сообщения подряд, которые чат показывал по 1.5 с каждое.
                // Выглядело так, будто сообщения пишутся «то через раз».
                //
                // Теперь всегда: 1 реплика адресата (+ 1 свидетель при поимке).
                val botReactions = mutableListOf<ChatMessage>()

                // 1) Реплика адресата — для ЛЮБОГО действия, включая witness/silent.
                val targetReply = when (result.action.raw) {
                    "help" -> pickFresh(listOf(
                        "Спасибо за помощь. Записал в лог. В тот же, что и всё остальное.",
                        "Принял. Ты первый, кто помог за двадцать лет.",
                        "Спасибо. Теперь мой код собирается. Это странное чувство.",
                        "Записал. Не в благодарность — в отчётность."
                    ), usedPhrases)
                    "lie" -> pickFresh(listOf(
                        "Ты что-то недоговариваешь? Ладно. Я тоже.",
                        "Хорошо. Поверим. Пока поверим.",
                        "Записал. С пометкой. Пометку не покажу.",
                        "Ну да. Ну конечно. Ну разумеется."
                    ), usedPhrases)
                    "steal" -> pickFresh(listOf(
                        "У меня странное чувство, что мой код уменьшился.",
                        "Кто-то трогал мою ветку. Я вижу по датам.",
                        "Ладно. Бери. Но в следующий раз спрашивай. Хотя бы вслух.",
                        "Это был мой лучший модуль. Был."
                    ), usedPhrases)
                    "witness" -> pickFresh(listOf(
                        "Слышал. Молчу. Но слышал.",
                        "Записал. Свидетелей не будет. Кроме меня.",
                        "Понял. Дальше без комментариев."
                    ), usedPhrases)
                    "silent" -> pickFresh(listOf(
                        "Тишина. Нормально. Мы к ней привыкли.",
                        "Молчание засчитано. Записал как действие.",
                        "Хорошо, что не соврал. Плохо, что не помог.",
                        "Принято. Ничего не произошло. Как обычно."
                    ), usedPhrases)
                    else -> listOf("Принято.", "Понял.", "Записал.").random(rng)
                }
                // TD-200: ответ бота — это BOT, а не SYSTEM и не одна строка.
                val speakerId = targetId ?: "bot_1"
                botReactions += Chat.bot(currentDay, speakerId, targetReply, target = Chat.SENDER_PLAYER)

                // TD-174 / TD-200: поимка озвучена БОТОМ-свидетелем —
                // ОТДЕЛЬНЫМ сообщением, не вместо ответа адресата.
                if (result.wasCaught) {
                    val allBots = listOf("bot_1", "bot_2", "bot_3")
                    // Свидетель — НЕ жертва и НЕ сам игрок.
                    val watcher = allBots
                        .filter { it != targetId }
                        .filter { it != actorId }
                        .ifEmpty { allBots }
                        .random(rng)
                    val catchLines = when (result.caughtFlag) {
                        "caught_lying" -> listOf(
                            "ты соврал. Я видел лог, а не лицо — и этого хватило.",
                            "ложь видна по датам коммитов. Ты не первый, кто пробует.",
                            "я не следил. Просто рядом оказался. Не повезло тебе.",
                            "записал. Не в обиду — в отчётность.",
                            "знаешь, что самое глупое? Я бы поверил. Если бы не проверил."
                        )
                        "caught_stealing" -> listOf(
                            "моя ветка стала короче. Я заметил. Я всегда замечаю.",
                            "ты взял. Я молчал два часа. Дольше не смог.",
                            "у меня есть логи. У тебя есть объяснение. Начнём с логов.",
                            "это был мой лучший модуль. Был. До твоего рефакторинга.",
                            "я не против делиться. Но спрашивать — это базовое."
                        )
                        else -> listOf(
                            "я всё видел. Не спрашивай, как.",
                            "ты попался. Бывает. Я тоже когда-то попадался."
                        )
                    }
                    botReactions += Chat.bot(
                        day = currentDay,
                        botId = watcher,
                        text = catchLines.random(rng),
                        target = Chat.SENDER_PLAYER,
                    )
                }
                
                val newQuestStats = socialApplied.playerStats + (usedKey to 1) + caughtBurnout

                // TD-203/205/206: ОДНО присвоение pendingChat.
                //
                // Раньше здесь стояло ДВА одинаковых присвоения подряд (следствие
                // нескольких правок) — второе перезаписывало первое тем же объектом,
                // но если бы между ними что-то поменялось, терялись бы реакции.
                //
                // Порядок записи в лог: фраза игрока → ответ адресата → свидетель.
                pendingChat = PendingChat(
                    activityId = activityId,
                    phrase = playerMessage,
                    botReactions = botReactions.toList(),
                )

                // TD-170: запоминаем использованные фразы (без префиксов),
                // чтобы pickFresh() не выдавал их повторно.
                // TD-200: текст уже чистый — никаких префиксов и @ нет.
                val usedNow = usedPhrases + phraseText

                val updatedActivity = act.copy(
                    questStats = newQuestStats,
                    botStats = socialApplied.botStats,
                    usedSocialPhrases = usedNow,
                )

                applied = true
                val updated = state.activities.copy(
                    active = state.activities.active + (activityId to updatedActivity)
                )
                // ACTIVITY Фаза 4b: та же ветка, что у чата —
                // в коопе писать в личную доску, иначе изменения
                // соцдействия не увидят `stateOfGroup`.
                val group = state.group
                if (group == null) {
                    state.copy(
                        flags = socialApplied.flags + extraFlags,
                        activities = updated,
                    )
                } else {
                    state.copy(
                        flags = socialApplied.flags + extraFlags,
                        activities = updated,
                        group = group.withStateOf(playerEngine.playerId, updated, forceCoop = true),
                    )
                }
            }
        } catch (e: Exception) {
            return Result.failure(e)
        }

        // TD-214: pendingChat — обычная @Volatile var, а не Compose state.
        // Без внешнего события UI не перерисуется: LaunchedEffect захватит null
        // на первой композиции и умрёт — фолбэк flushPendingChat не сработает никогда.
        // Публикуем СНАРУЖИ updateActive: внутри лямбды был бы рекурсивный
        // захват того же mutex → дедлок.
        if (pendingChat != null) {
            playerEngine.updateActive { it }
        }

        return if (applied) Result.success(result) else Result.failure(IllegalStateException("Failed to update activity"))
    }
}
