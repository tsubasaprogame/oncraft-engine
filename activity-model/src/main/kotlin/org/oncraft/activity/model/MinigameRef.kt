package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * ACTIVITY Фаза 5: ссылка на мини-игру из шага квеста.
 *
 * ## Почему `gameId` строкой, а не типом `Minigame`
 *
 * `:activity-model` **не зависит** от `:minigame-model` — это требование
 * `LayerRulesTest`. Иначе модель квеста начала бы знать про «Бомбер»
 * и «Цитадели», и новая игра требовала бы правки модели.
 *
 * Поэтому шаг хранит только идентификатор и конфигурацию входа.
 * Резолв в настоящую игру делает реестр на слое выше.
 *
 * ## Почему исходы — списки `Action`
 *
 * `onWin`/`onLose` — те же действия, что у `Choice.onComplete`: победа
 * в мини-игре ставит флаг, выдаёт предмет, двигает стат. Отдельный
 * механизм наград означал бы второй способ делать то же самое.
 *
 * @param gameId идентификатор игры в реестре: `"bomber"`
 * @param configId ключ в `content/minigames/`; `null` — игра использует
 *   единственный встроенный конфиг
 * @param onWin действия при победе
 * @param onLose действия при поражении
 * @param onAbort действия при выходе из игры
 */
data class MinigameRef @JsonCreator constructor(
    @JsonProperty("gameId") val gameId: String,
    @JsonProperty("configId") val configId: String? = null,
    @JsonProperty("onWin") val onWin: List<Action> = emptyList(),
    @JsonProperty("onLose") val onLose: List<Action> = emptyList(),
    @JsonProperty("onAbort") val onAbort: List<Action> = emptyList(),
) {
    init {
        require(gameId.isNotBlank()) { "MinigameRef.gameId must not be blank" }
    }
}
