package org.oncraft.replay.save

import org.slf4j.LoggerFactory
import java.util.concurrent.atomic.AtomicLong

/**
 * TD-230 Фаза 3.5: когда снимать автосейв.
 *
 * ## Почему по событию, а не по таймеру
 *
 * Проверено арифметикой (TD-230 §3):
 *  - автосейв каждые 3 с — сериализация всего `SystemState` 20 раз в минуту;
 *  - раз в 5 минут — реплей переигрывает 9000 тиков при загрузке.
 *
 * События дешевле: они редки, совпадают с естественными границами состояния,
 * и в этот момент игрок всё равно не ждёт отклика.
 *
 * ## Страховка по тикам
 *
 * Если событий долго нет (игрок просто летит), состояние копится. Поэтому
 * есть верхняя граница: раз в [maxTicksBetweenSaves] тиков автосейв снимается
 * принудительно. Это и есть предел длины реплея.
 *
 * ## Почему класс не пишет сам
 *
 * Он **решает**, а не выполняет. Запись — дело вызывающего: в игре это
 * отдельная корутина, в тестах — прямой вызов. Так менеджер остаётся
 * синхронным и предсказуемым, а решение «пора» проверяется без диска.
 */
class AutoSaveTrigger(
    /**
     * Сколько тиков допустимо без автосейва. 18 000 тиков при 30 Гц —
     * это 10 минут игры, верхняя граница длины реплея.
     */
    private val maxTicksBetweenSaves: Long = DEFAULT_MAX_TICKS,
) {

    /** Тик последнего снятого автосейва. `-1` — ещё ни одного. */
    private val lastSaveTick = AtomicLong(-1L)

    private val saveCounter = AtomicLong(0L)

    /** Сколько автосейвов снято — для диагностики и тестов. */
    val saveCount: Long get() = saveCounter.get()

    /**
     * Стоит ли сохраняться при текущем тике.
     *
     * @return `true`, если прошло не меньше [maxTicksBetweenSaves] с прошлого раза
     */
    fun shouldSaveOnTick(currentTick: Long): Boolean {
        val last = lastSaveTick.get()
        if (last < 0) return false // первый сейв делает явный вызов markSaved
        return currentTick - last >= maxTicksBetweenSaves
    }

    /**
     * Проверить событие-триггер.
     *
     * Все перечисленные события — естественные границы: состояние стабильно,
     * игрок не в середине действия.
     *
     * @param event имя события (совпадает с константами [Events])
     */
    fun shouldSaveOnEvent(event: String): Boolean = event in EVENT_TRIGGERS

    /**
     * Отметить, что автосейв снят на этом тике.
     *
     * Вызывать **после успешной записи**: если запись не удалась, точка
     * отсчёта не сдвигается, и следующая попытка случится раньше.
     */
    fun markSaved(tick: Long) {
        lastSaveTick.set(tick)
        saveCounter.incrementAndGet()
        log.debug("Autosave marked at tick {}", tick)
    }

    /** Сбросить состояние (новая система, новая сессия). */
    fun reset() {
        lastSaveTick.set(-1L)
    }

    /** Имена событий, по которым снимается автосейв. */
    object Events {
        const val SYSTEM_ENTERED = "system.entered"
        const val COMBAT_ENDED = "combat.ended"
        const val QUEST_STEP_CHANGED = "quest.step_changed"
        const val DOCKED = "ship.docked"
        const val GAME_QUIT = "game.quit"
    }

    companion object {
        private val log = LoggerFactory.getLogger(AutoSaveTrigger::class.java)

        /** 18 000 тиков при 30 Гц — 10 минут игры. */
        const val DEFAULT_MAX_TICKS: Long = 18_000L

        private val EVENT_TRIGGERS = setOf(
            Events.SYSTEM_ENTERED,
            Events.COMBAT_ENDED,
            Events.QUEST_STEP_CHANGED,
            Events.DOCKED,
            Events.GAME_QUIT,
        )
    }
}
