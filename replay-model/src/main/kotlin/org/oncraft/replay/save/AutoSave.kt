package org.oncraft.replay.save

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * TD-230 Фаза 3: автосейв — снапшот состояния плюс лог команд после него.
 *
 * ## Зачем такая форма
 *
 * Реплей = `AutoSave` + `commandLog`. Снапшот один — тяжёлый, сериализуется
 * редко; лог короткий — только команды **после** снапшота.
 *
 * `tick` и `seed` — не украшение:
 *  - `tick` — точка отсчёта: реплей начинает с неё и докручивает вперёд;
 *  - `seed` — без него RNG даст другую последовательность, и реплей
 *    разойдётся на первом же случайном решении (аудит: `Random(map.id + tick)`,
 *    где `map.id` стабилен, но `gameSeed` нужен для остальных генераторов).
 *
 * `formatVersion` — страховка на будущее: старая сборка должна понять, что
 * файл новее, и отказаться предсказуемо, а не упасть с загадочной ошибкой
 * Jackson на середине разбора.
 *
 * ## Почему JSON, а не бинарник
 *
 * Автосейв открывают руками при разборе бага. Читаемость важнее размера:
 * пара мегабайт на диск — не проблема, а «почему тут ровно 3 корабля»
 * без отладчика — проблема.
 */
data class AutoSave @JsonCreator constructor(
    @JsonProperty("formatVersion") val formatVersion: Int = CURRENT_FORMAT_VERSION,
    /** Тик, на котором снят снапшот. Реплей докручивает от него. */
    @JsonProperty("tick") val tick: Long,
    /** Семя мира: без него RNG не совпадёт. */
    @JsonProperty("seed") val seed: Long,
    /** Идентификатор системы, к которой относится снапшот. */
    @JsonProperty("systemId") val systemId: String,
    /** Состояние системы, сериализованное как JSON-объект. */
    @JsonProperty("systemState") val systemState: String,
    /** Состояние игрока, сериализованное как JSON-объект. */
    @JsonProperty("playerState") val playerState: String,
    /** Метка создания в UTC ISO-8601 — только для человека, на логику не влияет. */
    @JsonProperty("createdAtUtc") val createdAtUtc: String = "",
) {
    companion object {
        /**
         * Текущая версия формата.
         *
         * Поднимать при несовместимом изменении структуры. Читатель обязан
         * сравнить её со своей и отказаться, если файл новее.
         */
        const val CURRENT_FORMAT_VERSION: Int = 1
    }
}
