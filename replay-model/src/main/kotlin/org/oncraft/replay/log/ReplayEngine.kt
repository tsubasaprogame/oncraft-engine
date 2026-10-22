package org.oncraft.replay.log

import org.oncraft.replay.model.CommandKind
import org.oncraft.replay.model.LoggedCommand

/**
 * TD-230 Фаза 4: исполнение записанной команды.
 *
 * ## Зачем интерфейс, а не `when (kind)` в риплее
 *
 * Реплей не должен знать про `SystemSession` — иначе `:replay-model` потянет
 * игровые модули и потеряет независимость. Класс, знающий сессию, реализует
 * этот интерфейс; риплей лишь гоняет тики и передаёт команды исполнителю.
 *
 * ## Контракт отказоустойчивости
 *
 * `execute` **не бросает**. Команда, которую нельзя применить (битый payload,
 * удалённый корабль, изменившиеся правила), пропускается со счётчиком
 * пропусков. Реплей обязан дойти до конца: лучше потерять одну команду
 * и получить почти верное состояние, чем упасть и не получить ничего.
 */
interface CommandExecutor {

    /**
     * Применить команду.
     *
     * @return `true`, если команда применена
     */
    fun execute(command: LoggedCommand): Boolean
}

/**
 * Результат одного прогона реплея.
 *
 * `applied` и `skipped` — не украшение: расхождение между ними показывает,
 * насколько лог совместим с текущим кодом. Растущий `skipped` — сигнал, что
 * формат команды или правила поменялись и старые автосейвы стали неточными.
 */
data class ReplayResult(
    /** Сколько команд применено. */
    val applied: Int,
    /** Сколько пропущено (битые, неприменимые). */
    val skipped: Int,
    /** Тик, на котором закончился прогон. */
    val finalTick: Long,
    /** Сколько тиков пришлось докрутить. */
    val ticksAdvanced: Long,
) {
    val isClean: Boolean get() = skipped == 0
}

/**
 * Движок реплея.
 *
 * ## Алгоритм
 *
 * 1. Начать с состояния снапшота (`startTick`).
 * 2. Команды отсортированы по `(tick, sequence)` — порядок детерминирован.
 * 3. Для каждой команды: докрутить тики до её такта, затем выполнить.
 * 4. После последней — докрутить до `targetTick`.
 *
 * ## Почему докрутка отдельными тиками
 *
 * `tick(n)` с большим `n` внутри может вести себя иначе, чем `n` вызовов
 * `tick(1)`: регенерация привязана к `tick % interval`, ходы боя — к счётчику.
 * Докручивая по одному, реплей гарантированно повторяет ту же
 * последовательность, что была в живой игре.
 */
object ReplayEngine {

    /**
     * Проиграть команды поверх состояния, полученного из автосейва.
     *
     * @param startTick тик состояния снапшота
     * @param commands команды, отсортированные или нет — движок отсортирует сам
     * @param targetTick до какого тика докрутить после команд
     * @param tickOnce продвинуть симуляцию на один тик; **обязан** быть
     *   детерминированным
     * @param executor применить команду
     */
    fun replay(
        startTick: Long,
        commands: List<LoggedCommand>,
        targetTick: Long,
        tickOnce: () -> Unit,
        executor: CommandExecutor,
    ): ReplayResult {
        var applied = 0
        var skipped = 0
        var currentTick = startTick

        val ordered = commands.sortedWith(compareBy({ it.tick }, { it.sequence }))

        for (command in ordered) {
            // Команда из прошлого (раньше стартового тика) уже учтена
            // снапшотом. Применять её повторно — значит посчитать дважды.
            if (command.tick < startTick) continue

            while (currentTick < command.tick) {
                tickOnce()
                currentTick++
            }
            if (!CommandPayload.isReplayable(command.payload) &&
                command.kind != CommandKind.TURN_START
            ) {
                // Payload помечен как невоспроизводимый — команда потеряна
                // при записи. Считаем пропуск, но продолжаем.
                skipped++
                continue
            }
            val ok = try {
                executor.execute(command)
            } catch (e: Exception) {
                false
            }
            if (ok) applied++ else skipped++
        }

        while (currentTick < targetTick) {
            tickOnce()
            currentTick++
        }

        return ReplayResult(
            applied = applied,
            skipped = skipped,
            finalTick = currentTick,
            ticksAdvanced = currentTick - startTick,
        )
    }
}
