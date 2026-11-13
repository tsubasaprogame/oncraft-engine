package org.oncraft.app.slices.session

import kotlinx.coroutines.delay
import org.oncraft.session.api.FlightSession
import org.oncraft.session.api.WorldPhase
import org.oncraft.tick.model.TickAccumulator
import org.oncraft.tick.model.TickConfig

/**
 * Владелец игрового цикла.
 *
 * ## Зачем класс, а не `LaunchedEffect` в `Main.kt`
 *
 * До этой задачи цикл жил в Compose-корутине (`Main.kt:598-770`): он считал
 * тики, дёргал `session.tick(1)`, `aggregateTicker` и `tickReputationDecay`.
 * Из-за этого «отделить рендер от ядра» было физически нельзя: запустить
 * цикл без Compose не получалось, а значит внешний потребитель (3D-рендер,
 * реплей, тест) не мог прогнать мир.
 *
 * Теперь цикл живёт в `:slices-session` и зависит только от `:session-api`
 * и `:tick-model`. Всё, что относится к UI (обновление `worldState`, звуки,
 * авто-лендинг), приходит снаружи через [onTick].
 *
 * ## Почему `runOnce()` отдельно от `loop()`
 *
 * `loop()` спит `delay(...)` — в тесте это делает прогон медленным и
 * нестабильным. `runOnce()` делает ровно один шаг аккумулятора без
 * единого `delay` и без `System.nanoTime`, поэтому тест «число тиков не
 * зависит от частоты кадров» проверяет **математику**, а не тайминги.
 *
 * ## Что НЕ переехало сюда
 *
 * - `CombatHandlers.abortCombatIfRequested` / `autoContinueTurn` — это UI-слой;
 * - auto-land и навигация — тоже UI;
 * - обновление `worldState.combat*` — UI-состояние.
 *
 * Всё это остаётся в `Main.kt` внутри колбэка [onTick], порядок вызовов
 * сохранён таким, каким был до выноса.
 *
 * @param tickSource откуда брать сессию на каждом шаге. `null` — системы нет,
 *   шаг пропускается (но аккумулятор **не** сбрасывается: иначе при
 *   возврате в систему накопившееся время потерялось бы).
 * @param isPaused внешняя пауза. Пока `true`, тики не идут.
 *   Фаза мира (`PLANNING`) проверяется внутри — вызывающему не нужно
 *   дублировать это условие.
 * @param timeScale множитель скорости игры (0.5..5.0). Читается **на каждом**
 *   шаге, поэтому смена скорости подхватывается без пересоздания цикла.
 * @param onTick вызывается ровно один раз на логический тик, **после** `tick`.
 * @param onWorldTick вызывается один раз после пакета, в котором выполнен
 *   хотя бы один логический тик. Получает последнюю реально тикнувшую сессию
 *   и её игровое время.
 */
class GameLoop(
    private val tickSource: () -> FlightSession?,
    private val isPaused: () -> Boolean,
    private val timeScale: () -> Double,
    private val onTick: (FlightSession) -> Unit,
    private val onWorldTick: (FlightSession, Long) -> Unit = { _, _ -> },
    private val onTickBatchDone: (ranTicks: Boolean) -> Unit = {},
    /**
     * Сетевые действия других участников.
     *
     * Вызывается **между** пачками тиков, а не внутри них: правила
     * активности идут через `Mutex`, и вызов из середины тика дал бы
     * вложенный захват или ожидание на том же потоке.
     *
     * Ошибка приёма не останавливает цикл: сеть может отвалиться,
     * а игра должна продолжать тикать.
     */
    private val onNetworkDrain: suspend () -> Unit = {},
    private var accumulator: TickAccumulator = TickAccumulator(),
) {

    @Volatile
    private var stopped = false

    /**
     * Один шаг аккумулятора. Возвращает число выполненных логических тиков.
     *
     * Здесь нет ни `delay`, ни чтения часов — только чистая арифметика
     * [TickAccumulator] и побочные эффекты через колбэки. Именно это
     * делает цикл тестируемым и детерминированным.
     */
    fun runOnce(): Int {
        if (isPaused()) {
            onTickBatchDone(false)
            return 0
        }
        val session = tickSource()
        if (session == null) {
            onTickBatchDone(false)
            return 0
        }
        if (session.worldPhase == WorldPhase.PLANNING) {
            onTickBatchDone(false)
            return 0
        }

        val step = accumulator.step(timeScale())
        accumulator = step.next

        var ranTicks = 0
        var lastTicked: FlightSession? = null
        while (ranTicks < step.ticksToRun) {
            if (isPaused()) break
            // Сессию перезапрашиваем на каждом тике: за время шага
            // `sessionLoader` мог вернуть другую систему (переход).
            val current = tickSource() ?: break
            if (current.worldPhase == WorldPhase.PLANNING) break
            current.tick(1)
            ranTicks++
            lastTicked = current
            onTick(current)
            if (current.pendingPlayerDocking != null) break
        }

        lastTicked?.let { onWorldTick(it, it.gameTime.tick) }
        onTickBatchDone(ranTicks > 0)
        return ranTicks
    }

    /**
     * Полный цикл: спит [TickConfig.LOGIC_INTERVAL_MS] между шагами.
     *
     * Вызывать из корутины. Выход — [stop] или отмена корутины.
     */
    suspend fun loop() {
        while (!stopped) {
            delay(TickConfig.LOGIC_INTERVAL_MS)
            if (stopped) break
            // Сеть обрабатывается до тика: действие, пришедшее от другого
            // участника, должно успеть повлиять на этот тик, а не на следующий.
            runCatching { onNetworkDrain() }
            runOnce()
        }
    }

    /** Попросить цикл завершиться после текущего шага. */
    fun stop() {
        stopped = true
    }

    /** Сбросить накопленный остаток (например, при смене экрана). */
    fun resetAccumulator() {
        accumulator = TickAccumulator()
    }
}
