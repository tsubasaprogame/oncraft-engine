package org.oncraft.social.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonValue

/**
 * Идентификатор социального действия.
 *
 * Открыт для расширения: список задаётся конфигом.
 * Сериализуется как плоская строка ("help"), не как объект.
 *
 * Стандартные действия corelib: help, lie, steal, silent, witness.
 * Игра может добавить свои (gift, blackmail, trade_secret, ...).
 */
data class SocialActionId @JsonCreator(mode = JsonCreator.Mode.DELEGATING) constructor(
    @JsonValue val raw: String
) {
    companion object {
        val HELP    = SocialActionId("help")
        val LIE     = SocialActionId("lie")
        val STEAL   = SocialActionId("steal")
        val SILENT  = SocialActionId("silent")
        val WITNESS = SocialActionId("witness")
    }
}
