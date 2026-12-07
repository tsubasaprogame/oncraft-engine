package org.oncraft.replay.log

import org.oncraft.replay.model.CommandKind
import org.oncraft.replay.model.LoggedCommand

/**
 * TD-230 Фаза 1: append-only лог команд.
 *
 * **Зачем.** `InMemoryEventStore` хранит **события** (что случилось), реплей же
 * требует **команды** (что нажали). Без команд состояние нельзя воспроизвести:
 * события — следствие, а не причина.
 *
 * ## Проектные решения и почему именно так
 *
 * **Append-only.** Лог нельзя менять задним числом. Любая правка записи ломает
 * соответствие «лог ↔ состояние», и реплей молча разойдётся — самый дорогой
 * класс багов, потому что обнаруживается через месяцы.
 *
 * **Потокобезопасность без блокировок на чтении.** UI вызывает `applyCommand`
 * из корутины Compose, тик идёт из игрового цикла. Записи редкие, поэтому
 * `synchronized` на `append` — честная цена за корректность; чтения
 * (`snapshot`, `since`) возвращают **копию** под тем же локом, и дальше работают
 * с ней без удержания монитора.
 *
 * **Защита от роста.** Длинная сессия — миллионы команд. `maxEntries` не даёт
 * съесть память: старые записи отбрасываются, но **счётчик `dropped` растёт**.
 * Если `dropped > 0`, реплей от начала невозможен — и об этом нужно знать явно,
 * а не догадываться по странному поведению. Поэтому есть [isComplete].
 *
 * **Никакого вывода в консоль.** Лог — инфраструктура; диагностика через
 * исключения или счётчики, не через `println`. Иначе в релизной сборке
 * получим мегабайты шума.
 */
class CommandLog(
    /**
     * Верхняя граница записей. 200 000 команд — это несколько часов активной
     * игры; дальше автосейв (Фаза 3) всё равно обрежет историю.
     */
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) {

    private val lock = Any()

    private val entries = ArrayDeque<LoggedCommand>(INITIAL_CAPACITY)

    /** Монотонный счётчик: не сбрасывается при вытеснении старых записей. */
    private var sequence: Long = 0L

    /** Сколько записей вытеснено из-за [maxEntries]. */
    var dropped: Long = 0L
        private set

    /**
     * Записать команду.
     *
     * @param tick тик состояния **до** применения команды
     * @param playerId кто нажал
     * @param payload JSON аргументов
     * @return записанная команда (с присвоенным `sequence`)
     */
    fun append(tick: Long, playerId: String, kind: CommandKind, payload: String): LoggedCommand {
        require(tick >= 0) { "tick must be >= 0, got $tick" }
        require(playerId.isNotBlank()) { "playerId must not be blank" }
        synchronized(lock) {
            val entry = LoggedCommand(
                tick = tick,
                sequence = sequence++,
                playerId = playerId,
                kind = kind,
                payload = payload,
            )
            entries.addLast(entry)
            // Вытесняем пачкой, а не по одной: иначе на границе каждая
            // новая запись вызывает лишнюю проверку размера.
            while (entries.size > maxEntries) {
                entries.removeFirst()
                dropped++
            }
            return entry
        }
    }

    /** Все записи на момент вызова — снимок, не живая коллекция. */
    fun snapshot(): List<LoggedCommand> = synchronized(lock) { entries.toList() }

    /**
     * Записи после указанного тика (не включая команды самого тика [tick]).
     *
     * Используется реплеем: автосейв сделан на тике N, значит переигрывать
     * нужно всё, что пришло **после** N.
     */
    fun since(tick: Long): List<LoggedCommand> = synchronized(lock) {
        entries.filter { it.tick > tick }
    }

    /**
     * Записи, которые нужно переиграть поверх автосейва.
     *
     * Порядок — **строго `(tick, sequence)`**. Это не украшение: при сортировке
     * только по `tick` несколько команд одного тика получили бы произвольный
     * порядок, и реплей разошёлся бы с реальностью.
     */
    fun replayableSince(tick: Long): List<LoggedCommand> = synchronized(lock) {
        entries.filter { it.tick > tick }
            .sortedWith(compareBy({ it.tick }, { it.sequence }))
    }

    /**
     * Полный ли лог: `true`, если ни одна запись не вытеснена.
     *
     * При `false` реплей от начала сессии невозможен — только от автосейва.
     */
    fun isComplete(): Boolean = synchronized(lock) { dropped == 0L }

    /** Текущее число записей. */
    fun size(): Int = synchronized(lock) { entries.size }

    /** Очистить лог (после записи автосейва — история до него не нужна). */
    fun clear() {
        synchronized(lock) {
            entries.clear()
        }
    }

    /**
     * Обрезать историю до тика [tick]: оставить только записи после него.
     *
     * Вызывается после успешного автосейва — всё, что раньше, уже в снапшоте.
     * `sequence` **не сбрасывается**: он глобальный, иначе после обрезки
     * порядок команд из разных эпох станет несравнимым.
     */
    fun retainAfter(tick: Long) {
        synchronized(lock) {
            // Оставляем порядок и не пересоздаём коллекцию без нужды.
            while (entries.isNotEmpty() && entries.first().tick <= tick) {
                entries.removeFirst()
            }
        }
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES: Int = 200_000
        private const val INITIAL_CAPACITY = 256
    }
}
