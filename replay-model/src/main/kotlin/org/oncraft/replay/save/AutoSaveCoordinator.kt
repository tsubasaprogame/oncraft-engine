package org.oncraft.replay.save

import org.oncraft.player.model.PlayerState
import org.oncraft.replay.log.CommandLog
import org.oncraft.replay.model.LoggedCommand
import org.oncraft.system.state.SystemState

/**
 * TD-230 Фаза 3.5: единая точка «пора сохраниться».
 *
 * Связывает три части, которые по отдельности уже сделаны:
 * [AutoSaveTrigger] решает, [SessionSnapshotter] снимает, [AutoSaveService]
 * пишет. Без этого класса механизм существовал, но никто его не вызывал —
 * ровно та ситуация, из-за которой в проекте уже накопились «готовые,
 * но не подключённые» подсистемы.
 *
 * ## Отказоустойчивость
 *
 * Любая ошибка — `false`, игра продолжается. Автосейв не должен быть
 * источником падений: это удобство, а не условие игры.
 *
 * ## Порядок записи и обрезки лога
 *
 * Сначала **запись**, потом `commandLog.retainAfter(tick)`. Наоборот нельзя:
 * если обрезать лог и упасть при записи, команды потеряны и реплей невозможен.
 */
class AutoSaveCoordinator(
    private val trigger: AutoSaveTrigger,
    private val snapshotter: SessionSnapshotter,
    private val service: AutoSaveService,
    private val commandLog: CommandLog,
    private val seed: Long,
    /** Часы в UTC ISO-8601; вынесены, чтобы тесты не зависели от реального времени. */
    private val clockIso: () -> String = { "" },
) {

    /**
     * Сохраниться, если наступило событие-триггер.
     *
     * @return `true`, если автосейв записан
     */
    fun onEvent(
        event: String,
        state: SystemState,
        player: PlayerState.Active?,
    ): Boolean {
        if (!trigger.shouldSaveOnEvent(event)) return false
        return save(state, player)
    }

    /**
     * Сохраниться, если прошло слишком много тиков без автосейва.
     *
     * @return `true`, если автосейв записан
     */
    fun onTick(state: SystemState, player: PlayerState.Active?): Boolean {
        if (!trigger.shouldSaveOnTick(state.tick)) return false
        return save(state, player)
    }

    /** Снять автосейв немедленно (выход из игры, ручной вызов). */
    fun forceSave(state: SystemState, player: PlayerState.Active?): Boolean = save(state, player)

    /** Тик последнего успешного автосейва в этой сессии. `null` — ещё не было. */
    private var lastSavedTick: Long? = null

    /**
     * Записать автосейв.
     *
     * @return `false` при любой ошибке: игра продолжается без сохранения
     */
    fun save(state: SystemState, player: PlayerState.Active?): Boolean = try {
        // Команды после последнего автосейва — именно они нужны реплею.
        // Тик берём из памяти, а не из файла: чтение с диска на каждый сейв
        // бессмысленно дорого и может само упасть.
        val commands: List<LoggedCommand> = lastSavedTick?.let { commandLog.replayableSince(it) }
            ?: commandLog.snapshot()

        val snapshot = snapshotter.capture(
            state = state,
            player = player,
            seed = seed,
            commands = commands,
            createdAtUtc = clockIso(),
        )
        if (snapshot == null) {
            false
        } else if (!service.write(snapshot)) {
            false
        } else {
            // Лог обрезаем ТОЛЬКО после успешной записи: иначе при сбое
            // записи потеряем команды и реплей станет невозможен.
            commandLog.retainAfter(state.tick)
            trigger.markSaved(state.tick)
            lastSavedTick = state.tick
            true
        }
    } catch (e: Exception) {
        false
    }
}
