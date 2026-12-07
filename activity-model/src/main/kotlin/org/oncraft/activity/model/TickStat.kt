package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * ACTIVITY Фаза 5: убывающий или растущий ресурс на входе в шаг.
 *
 * Нужен квестам с исчерпаемым ресурсом: «Эдельвейс» — кислород на
 * поверхности, «Стелс» — боеприпасы, «Музыкальный фестиваль» — время.
 *
 * ## Почему не `ADD_QUEST_STAT` на каждом шаге
 *
 * Если шагов двенадцать, это двенадцать действий в JSON на каждую
 * активность — и любая вставка нового шага в середину молча выпадает
 * из цепочки. Здесь список объявляется один раз на шаге.
 *
 * ## Почему применяется только на ПЕРВОМ входе
 *
 * Иначе точка возврата превращается в фарм: игрок ходит туда-обратно,
 * и ресурс тикает бесконечно. Проверка идёт по счётчику посещений
 * ([ActiveActivity.visitCount]) до инкремента этого входа.
 *
 * @param stat ключ в `questStats`
 * @param amount изменение за вход; отрицательное — расход
 */
data class TickStat @JsonCreator constructor(
    @JsonProperty("stat") val stat: String,
    @JsonProperty("amount") val amount: Int,
) {
    init {
        require(stat.isNotBlank()) { "TickStat.stat must not be blank" }
    }
}
