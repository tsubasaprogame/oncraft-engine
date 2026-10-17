package org.oncraft.stat.engine

import org.oncraft.stat.model.StatId

/**
 * Конвертер между Map<String,Int> (runtime-хранение в PlayerState/ActiveActivity)
 * и Map<StatId,Int> (API StatEngine).
 *
 * Один источник правды для конвертации. Не дублировать в адаптерах.
 */
object StatMapConverter {

    fun toStatId(raw: Map<String, Int>): Map<StatId, Int> =
        raw.mapKeys { StatId(it.key) }

    fun toRaw(map: Map<StatId, Int>): Map<String, Int> =
        map.mapKeys { it.key.raw }
}
