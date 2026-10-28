package org.oncraft.ui.desktop.minigame

import org.oncraft.activity.model.MinigameRef
import org.oncraft.minigame.bomber.BomberConfig
import org.oncraft.minigame.bomber.BomberGame
import org.oncraft.minigame.bomber.BomberMove
import org.oncraft.minigame.bomber.BomberState
import org.oncraft.minigame.model.MinigameOutcome

/**
 * ACTIVITY Фаза 5: мост между квестом и мини-игрой.
 *
 * ## Почему отдельный класс, а не всё в Composable
 *
 * Контракт `Minigame` — чистая функция, и вся логика прогона (какие ходы
 * доступны, что стало после хода, закончилась ли игра) тестируется на
 * числах без Compose. Composable тогда рисует готовое состояние — по тому же
 * принципу, что и `ShipLodBenchmark`: там тест считает **операции**, а не
 * кадры.
 *
 * ## Почему реестр, а не `when (gameId)`
 *
 * Каждая новая игра — значение в карте, а не ветка в UI. Если экран начнёт
 * знать про «Бомбер» и «Цитадели» по именам, добавление третьей игры
 * потребует правки экрана.
 */
object MinigameSession {

    /**
     * Игра по идентификатору из `MinigameRef`.
     *
     * Возвращает `null` для неизвестной игры: контент может ссылаться на игру,
     * которой в этой сборке ещё нет — это должно быть диагностикой, а не
     * падением квеста.
     */
    fun isKnown(ref: MinigameRef): Boolean = ref.gameId in KNOWN

    /** Идентификаторы игр, доступных в этой сборке. */
    val knownGameIds: Set<String> get() = KNOWN

    private val KNOWN = setOf(BomberGame.gameId)

    /**
     * Начать партию «Бомбера».
     *
     * Seed выводится из `activityId`, `stepId` и соли из `MinigameRef`:
     * повторный вход на тот же шаг даёт тот же ветер. Иначе игрок мог бы
     * перезапускать игру до «удобного» ветра, а реплей разошёлся бы.
     */
    fun startBomber(
        config: BomberConfig,
        activityId: String,
        stepId: String,
    ): BomberState = BomberGame.initial(config, seedOf(activityId, stepId, config.seedSalt))

    /** Тот же ход на том же шаге — тот же seed. */
    fun seedOf(activityId: String, stepId: String, salt: Long): Long {
        var h = salt
        h = h * 31 + activityId.hashCode()
        h = h * 31 + stepId.hashCode()
        return h
    }

    /** Применить ход; нелегальный ход возвращает состояние без изменений. */
    fun applyBomber(state: BomberState, move: BomberMove, config: BomberConfig): BomberState =
        BomberGame.apply(state, move, config)

    /** Доступные ходы; пусто — игра закончена. */
    fun movesFor(state: BomberState, config: BomberConfig): List<BomberMove> =
        BomberGame.legalMoves(state, config)

    /** Исход или `null`, если игра продолжается. */
    fun outcomeFor(state: BomberState, config: BomberConfig): MinigameOutcome? =
        BomberGame.outcome(state, config)

    /**
     * Исход в строку для `ActivitySlices.completeMinigame`.
     *
     * Строка, а не `MinigameOutcome`: движок квестов не должен знать про
     * `:minigame-model` — то же правило, что у `Step.minigame`.
     */
    fun outcomeToWire(outcome: MinigameOutcome): String = when (outcome) {
        MinigameOutcome.Win -> "win"
        MinigameOutcome.Lose -> "lose"
        is MinigameOutcome.Abort -> "abort"
        is MinigameOutcome.Score -> if (outcome.value > 0) "win" else "lose"
    }
}
