package org.oncraft.stat.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonValue

/**
 * Идентификатор параметра, ресурса или модификатора.
 *
 * Открыт для расширения: список задаётся конфигом, не кодом.
 * Сериализуется как плоская строка ("stability"), не как объект.
 */
data class StatId @JsonCreator(mode = JsonCreator.Mode.DELEGATING) constructor(
    @JsonValue val raw: String
) {
    companion object {
        val STABILITY   = StatId("stability")
        val SPEED       = StatId("speed")
        val COMPAT      = StatId("compat")
        val READABILITY = StatId("readability")
        val AUTONOMY    = StatId("autonomy")
        val THROUGHPUT  = StatId("throughput")

        val ENERGY  = StatId("energy")
        val BURNOUT = StatId("burnout")
        val BID     = StatId("bid")
    }
}
